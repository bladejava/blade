package dev.bladejava.internal.run;

import dev.bladejava.internal.model.Problems;

import dev.bladejava.Blade;
import dev.bladejava.Db;
import dev.bladejava.Job;
import dev.bladejava.Problem;
import dev.bladejava.Read;
import dev.bladejava.Secret;
import dev.bladejava.Settings;
import dev.bladejava.User;
import dev.bladejava.Write;
import dev.bladejava.internal.data.Database;
import dev.bladejava.internal.data.Sql;
import dev.bladejava.internal.model.Crypto;
import dev.bladejava.internal.model.JsonCodec;
import dev.bladejava.internal.model.Logs;

import java.lang.System.Logger.Level;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Consumer;

/**
 * Discovers, validates, encrypts, persists, and reads {@link Settings} records and Blade's own built-in settings.
 * Reads always go to Postgres so changes on one server take effect on the very next call on every other server.
 */
public final class SettingsStore {
    public static final String BLADE_GROUP = "blade";
    private static final String ENC_KEY = "$enc";

    /** Thrown when a required setting has not been configured yet. Maps to HTTP 503 and job UNSET state. */
    public static final class Unset extends RuntimeException {
        public final String setting;
        public final List<String> missing;

        public Unset(String setting, List<String> missing) {
            super("Setting '" + setting + "' is not configured (missing: " + String.join(", ", missing) + "). Configure it on /blade.");
            this.setting = setting;
            this.missing = List.copyOf(missing);
        }
    }

    public enum FieldType { STRING, INT, LONG, DOUBLE, DECIMAL, BOOLEAN, ENUM, SECRET }

    public record FieldSpec(
            String name,
            String envName,
            FieldType type,
            boolean optional,
            Class<?> rawType,
            List<String> enumValues,
            Object defaultValue,
            boolean hasDefault) {}

    public record RecordSpec(
            String name,
            Class<?> recordClass,
            Constructor<?> canonicalConstructor,
            List<Method> accessors,
            List<FieldSpec> fields,
            boolean builtIn) {}

    public record Row(String name, long version, String values) {}

    public record AuditRow(long id, String setting, String field, Optional<Long> person, String actor, boolean isSecret, java.time.Instant changedAt) {}

    public record TotpRow(long id, String totpSecret) {}

    private final Database database;
    private final Crypto crypto;
    private final boolean online;
    private final Map<String, String> env; // empty in tests unless explicitly provided
    private final Map<Class<?>, Settings> provided; // passed to Blade.run(...)
    private final Map<String, RecordSpec> byName = new LinkedHashMap<>();
    private final Map<Class<?>, RecordSpec> byClass = new LinkedHashMap<>();
    private volatile Runnable wake = () -> {};

    SettingsStore(Database database, Crypto crypto, Collection<Class<?>> settingTypes,
                  Map<Class<?>, Settings> provided, Map<String, String> env, List<String> mistakes) {
        this(database, crypto, false, settingTypes, provided, env, mistakes);
    }

    SettingsStore(Database database, Crypto crypto, boolean online, Collection<Class<?>> settingTypes,
                  Map<Class<?>, Settings> provided, Map<String, String> env, List<String> mistakes) {
        this.database = database;
        this.crypto = crypto;
        this.online = online;
        this.provided = Map.copyOf(provided);
        this.env = Map.copyOf(env);
        registerBuiltIn();
        var sorted = new TreeMap<String, Class<?>>();
        for (var type : settingTypes) sorted.put(type.getName(), type);
        for (var type : provided.keySet()) sorted.put(type.getName(), type);
        for (var type : sorted.values()) {
            try {
                var spec = inspect(type);
                if (spec.name.equalsIgnoreCase(BLADE_GROUP)) {
                    mistakes.add(type.getName() + " cannot be named 'blade', which is reserved for Blade's own settings.");
                    continue;
                }
                if (byName.containsKey(spec.name)) {
                    mistakes.add("Two Settings records have the same name '" + spec.name + "': "
                            + byName.get(spec.name).recordClass.getName() + " and " + type.getName() + ". Rename one of them.");
                    continue;
                }
                byName.put(spec.name, spec);
                byClass.put(type, spec);
            } catch (IllegalStateException e) {
                mistakes.add(e.getMessage());
            }
        }
    }

    public void setWake(Runnable wake) {
        this.wake = wake;
    }

    public Crypto crypto() {
        return crypto;
    }

    /** Called by {@link Settings#get(Class)} wherever {@link Db} is available. */
    public static <T extends Settings> T current(Class<T> type) {
        Objects.requireNonNull(type, "Settings type must not be null");
        Database db = Database.CURRENT.isBound() ? Database.CURRENT.get().database
                : Database.READABLE.isBound() ? Database.READABLE.get() : null;
        if (db == null || db.service(SettingsStore.class) == null) {
            throw new IllegalStateException("Settings.get(" + type.getSimpleName() + ".class) can only be called where Db works "
                    + "(in a @Read, @Write without Job, job.save, job.retry, or job.once), not in a constructor, field initializer, or job body.");
        }
        return db.service(SettingsStore.class).get(type);
    }

    @SuppressWarnings("unchecked")
    public <T extends Settings> T get(Class<T> type) {
        var spec = byClass.get(type);
        if (spec == null) {
            throw new IllegalStateException(type.getName() + " is not a registered Settings record. Make sure it implements dev.bladejava.Settings.");
        }
        var row = readRow(spec.name);
        Map<String, Object> stored = row.map(r -> JsonCodec.parseObject(r.values)).orElse(Map.of());
        var fallbackProvided = row.isEmpty() ? provided.get(type) : null;
        var args = new Object[spec.fields.size()];
        var missing = new ArrayList<String>();
        for (int i = 0; i < spec.fields.size(); i++) {
            var field = spec.fields.get(i);
            Object resolved = resolveField(spec, field, stored, fallbackProvided, i, missing);
            args[i] = resolved;
        }
        if (!missing.isEmpty()) throw new Unset(spec.name, missing);
        try {
            return (T) spec.canonicalConstructor.newInstance(args);
        } catch (InvocationTargetException e) {
            if (e.getCause() instanceof Problem p) throw p;
            if (e.getCause() instanceof RuntimeException r) throw r;
            throw new IllegalStateException("Cannot instantiate setting " + spec.name, e.getCause());
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Cannot instantiate setting " + spec.name, e);
        }
    }

    private Object resolveField(RecordSpec spec, FieldSpec field, Map<String, Object> stored,
                                Settings fallbackProvided, int index, List<String> missing) {
        String envVal = envValue(field.envName);
        if (envVal != null) {
            Object parsed = parseStringValue(field, envVal);
            return field.optional ? Optional.of(parsed) : parsed;
        }
        if (stored.containsKey(field.name) && stored.get(field.name) != null) {
            Object raw = stored.get(field.name);
            Object parsed = readStoredValue(spec.name, field, raw);
            if (parsed != null) return field.optional ? Optional.of(parsed) : parsed;
        }
        if (fallbackProvided != null) {
            try {
                return spec.accessors.get(index).invoke(fallbackProvided);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("Cannot read provided setting " + spec.name + "." + field.name, e);
            }
        }
        if (field.hasDefault) {
            return field.defaultValue;
        }
        if (field.optional) {
            return Optional.empty();
        }
        missing.add(field.name);
        return null;
    }

    /** Reads a built-in Blade setting as a string (or default). Always fresh from Postgres / env. */
    public String bladeString(String fieldName, String fallback) {
        var spec = byName.get(BLADE_GROUP);
        var field = spec.fields.stream().filter(f -> f.name.equals(fieldName)).findFirst().orElseThrow();
        String envVal = envValue(field.envName);
        if (envVal != null) return envVal;
        var row = readRow(BLADE_GROUP);
        if (row.isPresent()) {
            var stored = JsonCodec.parseObject(row.get().values);
            if (stored.containsKey(fieldName) && stored.get(fieldName) != null) {
                Object val = readStoredValue(BLADE_GROUP, field, stored.get(fieldName));
                if (val instanceof Secret s) return s.value();
                if (val != null && !val.toString().isEmpty()) return val.toString();
            }
        }
        if (field.hasDefault && field.defaultValue != null) {
            if (field.defaultValue instanceof Optional<?> opt) {
                return opt.map(Object::toString).orElse(fallback);
            }
            return field.defaultValue.toString();
        }
        return fallback;
    }

    public long bladeLong(String fieldName, long fallback) {
        var raw = bladeString(fieldName, "");
        if (raw == null || raw.isBlank()) return fallback;
        try {
            return Long.parseLong(raw.strip());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    public String signupMode() {
        return bladeString("signup", "open").toLowerCase(Locale.ROOT);
    }

    public String twoFactorPolicy() {
        return bladeString("twoFactor", "optional").toLowerCase(Locale.ROOT);
    }

    public List<String> corsOrigins() {
        var raw = bladeString("corsOrigins", "");
        if (raw == null || raw.isBlank()) return List.of();
        var out = new ArrayList<String>();
        for (var part : raw.split(",")) {
            var clean = part.strip();
            while (clean.endsWith("/")) clean = clean.substring(0, clean.length() - 1);
            if (!clean.isEmpty()) out.add(clean);
        }
        return List.copyOf(out);
    }

    public List<String> blockedEmailDomains() {
        var raw = bladeString("blockedEmailDomains", "");
        if (raw == null || raw.isBlank()) return List.of();
        var out = new ArrayList<String>();
        for (var part : raw.split(",")) {
            var clean = part.strip().toLowerCase(Locale.ROOT);
            while (clean.startsWith(".") || clean.startsWith("@")) clean = clean.substring(1);
            while (clean.endsWith(".")) clean = clean.substring(0, clean.length() - 1);
            if (!clean.isEmpty()) out.add(clean);
        }
        return List.copyOf(out);
    }

    public Optional<String> envOptional(String envName) {
        return Optional.ofNullable(envValue(envName));
    }

    private String envValue(String envName) {
        if (envName == null || envName.isEmpty()) return null;
        String val = env.get(envName);
        return val != null && !val.isEmpty() ? val : null;
    }

    private Optional<Row> readRow(String name) {
        try {
            if (Database.CURRENT.isBound()) {
                return Sql.list(Row.class,
                        "select name, version, values::text as values from blade_settings where name = ?", name).stream().findFirst();
            }
            return database.statement(() -> Sql.list(Row.class,
                    "select name, version, values::text as values from blade_settings where name = ?", name).stream().findFirst());
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("Cannot read setting '" + name + "' from database", e);
        }
    }

    /** On startup, re-encrypts any secrets or 2FA keys that were decrypted using an older key in BLADE_SECRET=new,old. */
    public void reencryptAll() {
        if (!crypto.hasFallbackKeys()) return;
        int rotatedSettings = 0;
        int rotatedTotp = 0;
        try {
            var rows = database.statement(() -> Sql.list(Row.class, "select name, version, values::text as values from blade_settings"));
            for (var row : rows) {
                var map = new LinkedHashMap<>(JsonCodec.parseObject(row.values));
                boolean changed = false;
                for (var entry : map.entrySet()) {
                    if (entry.getValue() instanceof Map<?, ?> enc && enc.get(ENC_KEY) instanceof String cipher) {
                        var decrypted = crypto.decrypt(cipher);
                        if (decrypted.needsReencrypt()) {
                            map.put(entry.getKey(), JsonCodec.object(ENC_KEY, crypto.encrypt(decrypted.plaintext())));
                            changed = true;
                        }
                    }
                }
                if (changed) {
                    var json = JsonCodec.print(map);
                    database.statement(() -> Sql.run(
                            "update blade_settings set values = ?::jsonb, updated_at = now() where name = ? and version = ?",
                            json, row.name, row.version));
                    rotatedSettings++;
                }
            }
            var users = database.statement(() -> Sql.list(TotpRow.class,
                    "select id, totp_secret from blade_user where totp_secret is not null"));
            for (var user : users) {
                var decrypted = crypto.decrypt(user.totpSecret);
                if (decrypted.needsReencrypt()) {
                    var reencrypted = crypto.encrypt(decrypted.plaintext());
                    database.statement(() -> Sql.run("update blade_user set totp_secret = ? where id = ?", reencrypted, user.id));
                    rotatedTotp++;
                }
            }
            Logs.LOG.log(Level.INFO, "BLADE_SECRET rotation complete ({0} setting groups, {1} 2FA keys re-encrypted). The old key can now be removed.",
                    rotatedSettings, rotatedTotp);
        } catch (Crypto.Unreadable e) {
            Logs.LOG.log(Level.ERROR, "BLADE_SECRET rotation encountered unreadable secret: {0}", e.getMessage());
        } catch (Exception e) {
            Logs.LOG.log(Level.WARNING, "BLADE_SECRET rotation failed", e);
        }
    }

    public boolean hasMailConfigured() {
        try {
            return !bladeString("resendApiKey", "").isBlank()
                    || !bladeString("mailApiUrl", "").isBlank()
                    || !bladeString("smtpUrl", "").isBlank();
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Logs any missing required settings at startup so the operator knows what to fill in on /blade. */
    @SuppressWarnings("unchecked")
    public void logMissing(Consumer<Map<String, Object>> alert) {
        if (online && !hasMailConfigured()) {
            var msg = "Setting blade is missing mail configuration: configure resendApiKey (RESEND_API_KEY), mailApiUrl (MAIL_API_URL), or smtpUrl (SMTP_URL) on /blade.";
            Logs.LOG.log(Level.WARNING, msg);
            alert.accept(JsonCodec.object("kind", "settings", "setting", BLADE_GROUP, "missing", List.of("smtpUrl"), "text", msg));
        }
        for (var spec : byName.values()) {
            if (spec.builtIn) continue;
            try {
                get((Class<? extends Settings>) spec.recordClass);
            } catch (Unset e) {
                var msg = "Setting " + spec.name + " is missing required fields: " + String.join(", ", e.missing) + ". Configure it on /blade.";
                Logs.LOG.log(Level.WARNING, "Setting {0} is missing required fields: {1}. Configure it on /blade.",
                        spec.name, String.join(", ", e.missing));
                alert.accept(JsonCodec.object("kind", "settings", "setting", spec.name, "missing", e.missing, "text", msg));
            } catch (Crypto.Unreadable e) {
                Logs.LOG.log(Level.ERROR, "Setting {0} has unreadable secrets: {1}", spec.name, e.getMessage());
            } catch (RuntimeException ignored) {
                // Record compact constructor validation may fail until configured.
            }
        }
    }

    // ---- Admin API view & update

    public List<Map<String, Object>> describeAll() {
        var out = new ArrayList<Map<String, Object>>();
        // User settings first, then Blade's own settings
        for (var spec : byName.values()) {
            if (!spec.builtIn) out.add(describeOne(spec));
        }
        out.add(describeOne(byName.get(BLADE_GROUP)));
        return out;
    }

    private Map<String, Object> describeOne(RecordSpec spec) {
        var row = readRow(spec.name);
        long version = row.map(Row::version).orElse(0L);
        Map<String, Object> stored = row.map(r -> JsonCodec.parseObject(r.values)).orElse(Map.of());
        var fallbackProvided = !spec.builtIn && row.isEmpty() ? provided.get(spec.recordClass) : null;

        var fieldsOut = new ArrayList<Map<String, Object>>();
        var missingFields = new ArrayList<String>();
        boolean anyUnreadable = false;

        for (int i = 0; i < spec.fields.size(); i++) {
            var field = spec.fields.get(i);
            String envVal = envValue(field.envName);
            boolean lockedByEnv = envVal != null;
            boolean isSecret = field.type == FieldType.SECRET;
            boolean unreadable = false;
            String unreadableError = null;
            boolean hasValue = false;
            Object displayValue = null;

            if (lockedByEnv) {
                hasValue = true;
                displayValue = isSecret ? "***" : envVal;
            } else if (stored.containsKey(field.name) && stored.get(field.name) != null) {
                try {
                    Object parsed = readStoredValue(spec.name, field, stored.get(field.name));
                    if (parsed != null) {
                        hasValue = true;
                        displayValue = isSecret ? "***" : toDisplayValue(parsed);
                    }
                } catch (Crypto.Unreadable e) {
                    unreadable = true;
                    anyUnreadable = true;
                    hasValue = true; // NEVER looks empty!
                    unreadableError = e.getMessage();
                    displayValue = null;
                }
            } else if (fallbackProvided != null) {
                try {
                    Object val = spec.accessors.get(i).invoke(fallbackProvided);
                    if (val instanceof Optional<?> opt) val = opt.orElse(null);
                    if (val != null) {
                        hasValue = true;
                        displayValue = isSecret ? "***" : toDisplayValue(val);
                    }
                } catch (ReflectiveOperationException ignored) {}
            } else if (field.hasDefault) {
                Object val = field.defaultValue;
                if (val instanceof Optional<?> opt) val = opt.orElse(null);
                if (val != null) {
                    hasValue = true;
                    displayValue = isSecret ? "***" : toDisplayValue(val);
                }
            }

            if (!hasValue && !field.optional) missingFields.add(field.name);
            if (!hasValue && spec.builtIn && online && field.name.equals("smtpUrl") && !hasMailConfigured()) {
                missingFields.add(field.name);
            }

            var f = JsonCodec.object(
                    "name", field.name,
                    "envName", field.envName,
                    "type", field.type.name().toLowerCase(Locale.ROOT),
                    "optional", field.optional,
                    "secret", isSecret,
                    "hasValue", hasValue,
                    "lockedByEnv", lockedByEnv,
                    "unreadable", unreadable);
            if (!isSecret && displayValue != null) f.put("value", displayValue);
            if (unreadableError != null) f.put("error", unreadableError);
            if (!field.enumValues.isEmpty()) f.put("options", field.enumValues);
            fieldsOut.add(f);
        }

        return JsonCodec.object(
                "name", spec.name,
                "builtIn", spec.builtIn,
                "version", version,
                "missing", missingFields,
                "unreadable", anyUnreadable,
                "fields", fieldsOut);
    }

    /** Updates one settings group with optimistic locking (409 on conflict), encryption, audit log, and UNSET job wake-up. */
    public Map<String, Object> save(String name, long expectedVersion, Map<String, Object> submitted, User actor) throws Exception {
        var spec = byName.get(name);
        if (spec == null) throw new Problem("Unknown setting '" + name + "'");

        var currentRow = readRow(name);
        long currentVersion = currentRow.map(Row::version).orElse(0L);
        if (currentVersion != expectedVersion) {
            throw Problem.conflict("Setting '" + name + "' was modified by someone else (expected version "
                    + expectedVersion + ", current version " + currentVersion + "). Reload and try again.");
        }

        Map<String, Object> existing = currentRow.map(r -> new LinkedHashMap<>(JsonCodec.parseObject(r.values)))
                .orElseGet(LinkedHashMap::new);
        var updated = new LinkedHashMap<>(existing);
        var changedFields = new ArrayList<FieldSpec>();

        // Reject unknown fields
        var knownNames = spec.fields.stream().map(FieldSpec::name).collect(java.util.stream.Collectors.toSet());
        for (var key : submitted.keySet()) {
            if (!knownNames.contains(key)) throw Problems.of("Unknown setting field '" + key + "'", Optional.of(key));
        }

        String oldModelUrl = name.equals(BLADE_GROUP) && existing.get("modelUrl") instanceof String s ? s : "";
        String oldS3Endpoint = name.equals(BLADE_GROUP) && existing.get("s3Endpoint") instanceof String s ? s : "";
        String oldOidcUrl = name.equals(BLADE_GROUP) && existing.get("oidcUrl") instanceof String s ? s : "";
        String oldMailApiUrl = name.equals(BLADE_GROUP) && existing.get("mailApiUrl") instanceof String s ? s : "";

        for (var field : spec.fields) {
            if (!submitted.containsKey(field.name)) continue;
            Object raw = submitted.get(field.name);
            boolean lockedByEnv = envValue(field.envName) != null;

            if (field.type == FieldType.SECRET) {
                // Empty string or null means "no change" for Secret fields!
                if (raw == null || (raw instanceof String s && s.isEmpty())) continue;
                if (lockedByEnv) {
                    throw Problems.of(field.envName + " is fixed by the environment and cannot be changed", Optional.of(field.name));
                }
                if (!(raw instanceof String text)) {
                    throw Problems.of("'" + field.name + "' must be text", Optional.of(field.name));
                }
                updated.put(field.name, JsonCodec.object(ENC_KEY, crypto.encrypt(text)));
                changedFields.add(field);
                continue;
            }

            if (lockedByEnv) {
                String currentEnv = envValue(field.envName);
                String submittedStr = raw == null ? "" : raw.toString();
                if (!submittedStr.equals(currentEnv)) {
                    throw Problems.of(field.envName + " is fixed by the environment and cannot be changed", Optional.of(field.name));
                }
                continue;
            }

            if (raw == null || (raw instanceof String s && s.isEmpty() && field.type != FieldType.STRING)) {
                if (field.optional) {
                    if (updated.remove(field.name) != null) changedFields.add(field);
                    continue;
                }
                throw Problems.of("'" + field.name + "' is required", Optional.of(field.name));
            }
            if (raw instanceof String s && s.isEmpty() && field.optional) {
                if (updated.remove(field.name) != null) changedFields.add(field);
                continue;
            }

            Object parsed = parseSubmittedValue(field, raw);
            Object storedVal = toStoredJson(field, parsed);
            if (!Objects.equals(existing.get(field.name), storedVal)) {
                updated.put(field.name, storedVal);
                changedFields.add(field);
            }
        }

        // Contract 21: changing an address such as MODEL_URL, S3_ENDPOINT, OIDC_URL or MAIL_API_URL empties the key that would be sent there.
        if (name.equals(BLADE_GROUP)) {
            String newModelUrl = updated.get("modelUrl") instanceof String s ? s : "";
            if (!oldModelUrl.equals(newModelUrl) && !submitted.containsKey("modelKey")) {
                if (updated.remove("modelKey") != null) {
                    spec.fields.stream().filter(f -> f.name.equals("modelKey")).findFirst().ifPresent(changedFields::add);
                }
            }
            String newS3Endpoint = updated.get("s3Endpoint") instanceof String s ? s : "";
            boolean s3SecretProvided = submitted.get("s3SecretAccessKey") instanceof String s && !s.isEmpty();
            if (!oldS3Endpoint.isEmpty() && !oldS3Endpoint.equals(newS3Endpoint) && !s3SecretProvided) {
                if (updated.remove("s3SecretAccessKey") != null) {
                    spec.fields.stream().filter(f -> f.name.equals("s3SecretAccessKey")).findFirst().ifPresent(changedFields::add);
                }
            }
            String newOidcUrl = updated.get("oidcUrl") instanceof String s ? s : "";
            boolean oidcSecretProvided = submitted.get("oidcClientSecret") instanceof String s && !s.isEmpty();
            if (!oldOidcUrl.isEmpty() && !oldOidcUrl.equals(newOidcUrl) && !oidcSecretProvided) {
                if (updated.remove("oidcClientSecret") != null) {
                    spec.fields.stream().filter(f -> f.name.equals("oidcClientSecret")).findFirst().ifPresent(changedFields::add);
                }
            }
            String newMailApiUrl = updated.get("mailApiUrl") instanceof String s ? s : "";
            boolean mailApiKeyProvided = submitted.get("mailApiKey") instanceof String s && !s.isEmpty();
            if (!oldMailApiUrl.isEmpty() && !oldMailApiUrl.equals(newMailApiUrl) && !mailApiKeyProvided) {
                if (updated.remove("mailApiKey") != null) {
                    spec.fields.stream().filter(f -> f.name.equals("mailApiKey")).findFirst().ifPresent(changedFields::add);
                }
            }
        }

        // Validate against record constructor when all required fields are available (so Problem from compact constructor is shown at the form!)
        if (!spec.builtIn) {
            validateRecord(spec, updated);
        }

        String json = JsonCodec.print(updated);
        java.util.concurrent.Callable<Boolean> commitWork = () -> {
            int count;
            if (expectedVersion == 0) {
                count = Sql.run("insert into blade_settings(name, version, values, updated_at) values(?, 1, ?::jsonb, now()) on conflict (name) do nothing",
                        name, json);
            } else {
                count = Sql.run("update blade_settings set version = version + 1, values = ?::jsonb, updated_at = now() where name = ? and version = ?",
                        json, name, expectedVersion);
            }
            if (count != 1) return false;
            for (var field : changedFields) {
                Sql.run("insert into blade_settings_audit(setting, field, person, actor, is_secret) values(?, ?, ?, ?, ?)",
                        name, field.name, actor.id(), actor.name().isEmpty() ? actor.email() : actor.name(), field.type == FieldType.SECRET);
            }
            Sql.run("""
                    update blade_job set state = 'WORKING', wake_at = now(), reason = null, unset_setting = null, alert_at = null
                    where state = 'UNSET' and (unset_setting = ? or unset_setting is null)""", name);
            Database.CURRENT.get().wakeAfterCommit = true;
            return true;
        };
        boolean committed = Database.CURRENT.isBound() && !Database.CURRENT.get().readOnly
                ? commitWork.call()
                : database.write("blade/settings/" + name, Optional.of(actor), commitWork);

        if (!committed) {
            throw Problem.conflict("Setting '" + name + "' was modified concurrently. Reload and try again.");
        }
        if (!Database.CURRENT.isBound()) wake.run();
        return describeOne(spec);
    }

    public List<Map<String, Object>> auditLog(int limit) throws Exception {
        return database.statement(() -> Sql.list(AuditRow.class,
                "select id, setting, field, person, actor, is_secret, changed_at from blade_settings_audit order by id desc limit ?", limit))
                .stream()
                .map(r -> JsonCodec.object(
                        "id", r.id,
                        "setting", r.setting,
                        "field", r.field,
                        "actor", r.actor,
                        "secret", r.isSecret,
                        "changedAt", r.changedAt.toString()))
                .toList();
    }

    private void validateRecord(RecordSpec spec, Map<String, Object> candidate) {
        var args = new Object[spec.fields.size()];
        for (int i = 0; i < spec.fields.size(); i++) {
            var field = spec.fields.get(i);
            String envVal = envValue(field.envName);
            if (envVal != null) {
                Object parsed = parseStringValue(field, envVal);
                args[i] = field.optional ? Optional.of(parsed) : parsed;
            } else if (candidate.containsKey(field.name) && candidate.get(field.name) != null) {
                Object parsed = readStoredValue(spec.name, field, candidate.get(field.name));
                args[i] = field.optional ? Optional.ofNullable(parsed) : parsed;
            } else if (field.hasDefault) {
                args[i] = field.defaultValue;
            } else if (field.optional) {
                args[i] = Optional.empty();
            } else {
                return; // partial save is allowed; full record will still report missing until complete
            }
        }
        try {
            spec.canonicalConstructor.newInstance(args);
        } catch (InvocationTargetException e) {
            if (e.getCause() instanceof Problem p) throw p;
            throw new Problem("Invalid values for " + spec.name + ": " + e.getCause().getMessage());
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Cannot validate " + spec.name, e);
        }
    }

    // ---- Reflection & Conversion

    private void registerBuiltIn() {
        var fields = List.of(
                new FieldSpec("signup", "BLADE_SIGNUP", FieldType.ENUM, false, String.class, List.of("open", "invite", "closed"), "open", true),
                new FieldSpec("blockedEmailDomains", "BLADE_BLOCKED_EMAIL_DOMAINS", FieldType.STRING, true, String.class, List.of(), Optional.empty(), true),
                new FieldSpec("twoFactor", "BLADE_2FA", FieldType.ENUM, false, String.class, List.of("optional", "admin", "all"), "optional", true),
                new FieldSpec("corsOrigins", "BLADE_CORS_ORIGINS", FieldType.STRING, true, String.class, List.of(), Optional.empty(), true),
                new FieldSpec("alertUrl", "BLADE_ALERT_URL", FieldType.STRING, true, String.class, List.of(), Optional.empty(), true),
                new FieldSpec("filesGb", "BLADE_FILES_GB", FieldType.INT, false, Integer.class, List.of(), 10, true),
                new FieldSpec("jobDays", "BLADE_JOB_DAYS", FieldType.INT, false, Integer.class, List.of(), 90, true),
                new FieldSpec("resendApiKey", "RESEND_API_KEY", FieldType.SECRET, true, Secret.class, List.of(), Optional.empty(), true),
                new FieldSpec("mailApiUrl", "MAIL_API_URL", FieldType.STRING, true, String.class, List.of(), Optional.empty(), true),
                new FieldSpec("mailApiKey", "MAIL_API_KEY", FieldType.SECRET, true, Secret.class, List.of(), Optional.empty(), true),
                new FieldSpec("smtpUrl", "SMTP_URL", FieldType.SECRET, true, Secret.class, List.of(), Optional.empty(), true),
                new FieldSpec("googleClientId", "GOOGLE_CLIENT_ID", FieldType.STRING, true, String.class, List.of(), Optional.empty(), true),
                new FieldSpec("googleClientSecret", "GOOGLE_CLIENT_SECRET", FieldType.SECRET, true, Secret.class, List.of(), Optional.empty(), true),
                new FieldSpec("oidcUrl", "OIDC_URL", FieldType.STRING, true, String.class, List.of(), Optional.empty(), true),
                new FieldSpec("oidcClientId", "OIDC_CLIENT_ID", FieldType.STRING, true, String.class, List.of(), Optional.empty(), true),
                new FieldSpec("oidcClientSecret", "OIDC_CLIENT_SECRET", FieldType.SECRET, true, Secret.class, List.of(), Optional.empty(), true),
                new FieldSpec("model", "MODEL", FieldType.STRING, true, String.class, List.of(), Optional.empty(), true),
                new FieldSpec("modelUrl", "MODEL_URL", FieldType.STRING, true, String.class, List.of(), Optional.empty(), true),
                new FieldSpec("modelKey", "MODEL_KEY", FieldType.SECRET, true, Secret.class, List.of(), Optional.empty(), true),
                new FieldSpec("anthropicApiKey", "ANTHROPIC_API_KEY", FieldType.SECRET, true, Secret.class, List.of(), Optional.empty(), true),
                new FieldSpec("openaiApiKey", "OPENAI_API_KEY", FieldType.SECRET, true, Secret.class, List.of(), Optional.empty(), true),
                new FieldSpec("geminiApiKey", "GEMINI_API_KEY", FieldType.SECRET, true, Secret.class, List.of(), Optional.empty(), true),
                new FieldSpec("openrouterApiKey", "OPENROUTER_API_KEY", FieldType.SECRET, true, Secret.class, List.of(), Optional.empty(), true),
                new FieldSpec("deepseekApiKey", "DEEPSEEK_API_KEY", FieldType.SECRET, true, Secret.class, List.of(), Optional.empty(), true),
                new FieldSpec("modelTokensPerDay", "MODEL_TOKENS_PER_DAY", FieldType.LONG, false, Long.class, List.of(), 2_000_000L, true),
                new FieldSpec("s3Endpoint", "S3_ENDPOINT", FieldType.STRING, true, String.class, List.of(), Optional.empty(), true),
                new FieldSpec("s3Bucket", "S3_BUCKET", FieldType.STRING, true, String.class, List.of(), Optional.empty(), true),
                new FieldSpec("s3Region", "S3_REGION", FieldType.STRING, true, String.class, List.of(), "auto", true),
                new FieldSpec("s3AccessKeyId", "S3_ACCESS_KEY_ID", FieldType.STRING, true, String.class, List.of(), Optional.empty(), true),
                new FieldSpec("s3SecretAccessKey", "S3_SECRET_ACCESS_KEY", FieldType.SECRET, true, Secret.class, List.of(), Optional.empty(), true),
                new FieldSpec("s3PublicUrl", "S3_PUBLIC_URL", FieldType.STRING, true, String.class, List.of(), Optional.empty(), true));
        byName.put(BLADE_GROUP, new RecordSpec(BLADE_GROUP, Settings.class, null, List.of(), fields, true));
    }

    public static RecordSpec inspect(Class<?> type) {
        if (!Settings.class.isAssignableFrom(type) || !type.isRecord()) {
            throw new IllegalStateException(type.getName() + " implements Settings, so it must be a Java record.");
        }
        var components = List.of(type.getRecordComponents());
        if (components.isEmpty()) {
            throw new IllegalStateException(type.getName() + " implements Settings, so it must have at least one component.");
        }
        Constructor<?> canonical;
        try {
            canonical = type.getDeclaredConstructor(components.stream().map(RecordComponent::getType).toArray(Class<?>[]::new));
            canonical.setAccessible(true);
        } catch (NoSuchMethodException e) {
            throw new AssertionError("Every record has a canonical constructor", e);
        }
        Object defaults = null;
        try {
            var noArg = type.getDeclaredConstructor();
            noArg.setAccessible(true);
            defaults = noArg.newInstance();
        } catch (NoSuchMethodException ignored) {
            // No default values.
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Default constructor of Settings record " + type.getName() + " failed: " + e.getCause(), e);
        }

        var accessors = new ArrayList<Method>(components.size());
        var fields = new ArrayList<FieldSpec>(components.size());
        String prefix = upperSnake(type.getSimpleName());
        for (var c : components) {
            var accessor = c.getAccessor();
            accessor.setAccessible(true);
            accessors.add(accessor);
            Object defVal = null;
            boolean hasDef = false;
            if (defaults != null) {
                try {
                    defVal = accessor.invoke(defaults);
                    hasDef = true;
                } catch (ReflectiveOperationException e) {
                    throw new IllegalStateException("Cannot read default value of " + type.getName() + "." + c.getName(), e);
                }
            }
            fields.add(inspectField(type, prefix, c, defVal, hasDef));
        }
        return new RecordSpec(type.getSimpleName(), type, canonical, List.copyOf(accessors), List.copyOf(fields), false);
    }

    private static FieldSpec inspectField(Class<?> owner, String prefix, RecordComponent component, Object defVal, boolean hasDef) {
        Type generic = component.getGenericType();
        boolean optional = false;
        Type inner = generic;
        if (generic instanceof ParameterizedType pt && pt.getRawType() == Optional.class) {
            optional = true;
            inner = pt.getActualTypeArguments()[0];
        }
        if (!(inner instanceof Class<?> raw)) {
            throw unsupported(owner, component);
        }
        FieldType ft;
        List<String> enumValues = List.of();
        if (raw == String.class) ft = FieldType.STRING;
        else if (raw == int.class || raw == Integer.class) ft = FieldType.INT;
        else if (raw == long.class || raw == Long.class) ft = FieldType.LONG;
        else if (raw == double.class || raw == Double.class) ft = FieldType.DOUBLE;
        else if (raw == BigDecimal.class) ft = FieldType.DECIMAL;
        else if (raw == boolean.class || raw == Boolean.class) ft = FieldType.BOOLEAN;
        else if (raw == Secret.class) ft = FieldType.SECRET;
        else if (raw.isEnum()) {
            ft = FieldType.ENUM;
            enumValues = Arrays.stream(raw.getEnumConstants()).map(e -> ((Enum<?>) e).name()).toList();
        } else {
            throw unsupported(owner, component);
        }
        var envName = prefix + "_" + upperSnake(component.getName());
        return new FieldSpec(component.getName(), envName, ft, optional, raw, enumValues, defVal, hasDef);
    }

    private static IllegalStateException unsupported(Class<?> owner, RecordComponent component) {
        return new IllegalStateException("Field '" + component.getName() + "' of Settings record " + owner.getName()
                + " has type " + component.getGenericType().getTypeName()
                + ", which Settings does not support. Use String, int, long, double, BigDecimal, boolean, an enum, Secret, or Optional of these.");
    }

    public static String upperSnake(String camel) {
        var sb = new StringBuilder();
        for (int i = 0; i < camel.length(); i++) {
            char c = camel.charAt(i);
            if (i > 0 && Character.isUpperCase(c) && (Character.isLowerCase(camel.charAt(i - 1))
                    || (i + 1 < camel.length() && Character.isLowerCase(camel.charAt(i + 1))))) {
                sb.append('_');
            }
            sb.append(Character.toUpperCase(c));
        }
        return sb.toString();
    }

    private Object readStoredValue(String groupName, FieldSpec field, Object raw) {
        if (raw == null) return null;
        if (field.type == FieldType.SECRET) {
            if (raw instanceof Map<?, ?> enc && enc.get(ENC_KEY) instanceof String cipher) {
                return new Secret(crypto.decrypt(cipher).plaintext());
            }
            throw new Crypto.Unreadable("Secret '" + groupName + "." + field.name + "' is not properly encrypted", null);
        }
        return parseSubmittedValue(field, raw);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Object parseStringValue(FieldSpec field, String text) {
        try {
            return switch (field.type) {
                case STRING -> text;
                case SECRET -> new Secret(text);
                case INT -> Integer.parseInt(text.strip());
                case LONG -> Long.parseLong(text.strip());
                case DOUBLE -> {
                    double v = Double.parseDouble(text.strip());
                    if (!Double.isFinite(v)) throw new IllegalArgumentException();
                    yield v;
                }
                case DECIMAL -> new BigDecimal(text.strip());
                case BOOLEAN -> {
                    var s = text.strip().toLowerCase(Locale.ROOT);
                    if (s.equals("true") || s.equals("1") || s.equals("yes")) yield true;
                    if (s.equals("false") || s.equals("0") || s.equals("no")) yield false;
                    throw new IllegalArgumentException();
                }
                case ENUM -> {
                    if (field.rawType == String.class) {
                        if (!field.enumValues.contains(text.strip())) throw new IllegalArgumentException();
                        yield text.strip();
                    }
                    yield Enum.valueOf((Class<Enum>) field.rawType, text.strip());
                }
            };
        } catch (IllegalArgumentException e) {
            throw Problems.of("'" + field.name + "' has an invalid value: " + text, Optional.of(field.name));
        }
    }

    private static Object parseSubmittedValue(FieldSpec field, Object raw) {
        return switch (field.type) {
            case STRING -> {
                if (raw instanceof String s) yield s;
                throw Problems.of("'" + field.name + "' must be text", Optional.of(field.name));
            }
            case SECRET -> {
                if (raw instanceof String s) yield new Secret(s);
                throw Problems.of("'" + field.name + "' must be text", Optional.of(field.name));
            }
            case INT -> {
                if (raw instanceof BigDecimal bd) {
                    try { yield bd.intValueExact(); } catch (ArithmeticException e) { throw Problems.of("'" + field.name + "' must be an integer", Optional.of(field.name)); }
                }
                if (raw instanceof Number n) yield n.intValue();
                if (raw instanceof String s) yield parseStringValue(field, s);
                throw Problems.of("'" + field.name + "' must be an integer", Optional.of(field.name));
            }
            case LONG -> {
                if (raw instanceof BigDecimal bd) {
                    try { yield bd.longValueExact(); } catch (ArithmeticException e) { throw Problems.of("'" + field.name + "' must be a whole number", Optional.of(field.name)); }
                }
                if (raw instanceof Number n) yield n.longValue();
                if (raw instanceof String s) yield parseStringValue(field, s);
                throw Problems.of("'" + field.name + "' must be a whole number", Optional.of(field.name));
            }
            case DOUBLE -> {
                if (raw instanceof Number n) {
                    double v = n.doubleValue();
                    if (!Double.isFinite(v)) throw Problems.of("'" + field.name + "' must be a finite number", Optional.of(field.name));
                    yield v;
                }
                if (raw instanceof String s) yield parseStringValue(field, s);
                throw Problems.of("'" + field.name + "' must be a number", Optional.of(field.name));
            }
            case DECIMAL -> {
                if (raw instanceof BigDecimal bd) yield bd;
                if (raw instanceof String s) yield parseStringValue(field, s);
                if (raw instanceof Number n) yield new BigDecimal(n.toString());
                throw Problems.of("'" + field.name + "' must be a decimal number", Optional.of(field.name));
            }
            case BOOLEAN -> {
                if (raw instanceof Boolean b) yield b;
                if (raw instanceof String s) yield parseStringValue(field, s);
                throw Problems.of("'" + field.name + "' must be true or false", Optional.of(field.name));
            }
            case ENUM -> {
                if (raw instanceof String s) yield parseStringValue(field, s);
                throw Problems.of("'" + field.name + "' must be one of " + String.join(", ", field.enumValues), Optional.of(field.name));
            }
        };
    }

    private static Object toStoredJson(FieldSpec field, Object parsed) {
        return switch (field.type) {
            case DECIMAL -> parsed.toString();
            case ENUM -> parsed instanceof Enum<?> e ? e.name() : parsed.toString();
            default -> parsed;
        };
    }

    private static Object toDisplayValue(Object value) {
        if (value instanceof Enum<?> e) return e.name();
        if (value instanceof BigDecimal bd) return bd.toString();
        return value;
    }

    /** Suggests a Settings record declaration for an environment variable name (used in System.getenv startup errors). */
    public static String suggestRecord(String envVar) {
        if (envVar == null || envVar.isBlank()) {
            return "record AppConfig(String value) implements Settings {}";
        }
        var clean = envVar.replaceAll("[^A-Za-z0-9_]", "_");
        var parts = clean.split("_", 2);
        String recordName = pascal(parts[0]);
        String fieldName = parts.length > 1 && !parts[1].isEmpty() ? camel(parts[1]) : "value";
        boolean likelySecret = clean.contains("SECRET") || clean.contains("KEY") || clean.contains("TOKEN") || clean.contains("PASSWORD");
        String fieldType = likelySecret ? "Secret" : "String";
        return "record " + recordName + "(" + fieldType + " " + fieldName + ") implements Settings {}";
    }

    private static String pascal(String word) {
        var lower = word.toLowerCase(Locale.ROOT);
        if (lower.isEmpty()) return "Config";
        return Character.toUpperCase(lower.charAt(0)) + lower.substring(1);
    }

    private static String camel(String snake) {
        var parts = snake.toLowerCase(Locale.ROOT).split("_+");
        var sb = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (parts[i].isEmpty()) continue;
            if (sb.isEmpty()) sb.append(parts[i]);
            else sb.append(Character.toUpperCase(parts[i].charAt(0))).append(parts[i].substring(1));
        }
        return sb.isEmpty() ? "value" : sb.toString();
    }
}
