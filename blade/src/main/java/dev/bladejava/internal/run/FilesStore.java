package dev.bladejava.internal.run;

import dev.bladejava.internal.model.Uploads;

import dev.bladejava.internal.model.Bridge;

import dev.bladejava.Problem;
import dev.bladejava.Upload;
import dev.bladejava.User;
import dev.bladejava.internal.data.Database;
import dev.bladejava.internal.data.Sql;
import dev.bladejava.internal.model.Crypto;
import dev.bladejava.internal.model.JsonCodec;
import dev.bladejava.internal.model.Logs;
import dev.bladejava.internal.model.Problems;
import dev.bladejava.internal.model.Types;

import java.lang.System.Logger.Level;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Stores, validates, signs, and serves {@link Upload} files backed by {@code blade_file} in Postgres,
 * or by S3/R2 object storage via {@link ObjectStorage} when configured (keeping only metadata and empty {@code data} in Postgres).
 */
public final class FilesStore implements Uploads {
    public static final int MAX_FILE_BYTES = 25 * 1024 * 1024;
    /** Each upload is read into memory first, so together they take at most a quarter of the heap. */
    public static final int UPLOADS_AT_ONCE = (int) Math.clamp(Runtime.getRuntime().maxMemory() / (4L * MAX_FILE_BYTES), 2, 16);
    public static final long MAX_PRESIGN_FILE_BYTES = 5L * 1024L * 1024L * 1024L;
    public static final long USER_LIMIT_BYTES = 1024L * 1024L * 1024L;
    public static final long GUEST_TOTAL_LIMIT_BYTES = 1024L * 1024L * 1024L;
    public static final long UNVERIFIED_USER_LIMIT_BYTES = 50L * 1024L * 1024L;
    public static final long SIGNED_URL_TTL_SECONDS = 3600L;
    public static final Duration PRESIGN_PUT_TTL = Duration.ofMinutes(15);
    private static final byte[] EMPTY_BYTES = new byte[0];
    private static final Set<String> PRESIGN_FIELDS = Set.of("name", "type", "size");

    public static final Set<String> INLINE_TYPES = Set.of(
            "image/png", "image/jpeg", "image/gif", "image/webp",
            "application/pdf", "video/mp4", "audio/mpeg");

    /** Bound during call argument parsing and result serialization so Upload can access FilesStore. */
    /** Bound while parsing caller arguments so ownership can be enforced on uploaded file IDs. */
    /** Bound while printing action JSON responses so Upload values include signed or public download URLs. */

    /** File quota exceeded (mapped to HTTP 413). */
    public static final class QuotaExceeded extends RuntimeException {
        public QuotaExceeded(String message) {
            super(message);
        }
    }

    public record FileMeta(UUID id, Optional<Long> owner, String name, String contentType, long size,
                           Optional<String> storageKey, boolean isPublic) {}

    public record DeletedKey(Optional<String> storageKey) {}

    public record Download(String name, String contentType, byte[] data) {}

    private final Database database;
    private final Crypto crypto;
    private final SettingsStore settings;
    private final ObjectStorage objectStorage;

    public FilesStore(Database database, Crypto crypto, SettingsStore settings) {
        this.database = database;
        this.crypto = crypto;
        this.settings = settings;
        this.objectStorage = new ObjectStorage(settings);
    }

    public ObjectStorage objectStorage() {
        return objectStorage;
    }

    /** Stores an uploaded file for this user after enforcing per-file, user, guest, unverified, and total quotas. */
    public UUID upload(User user, String rawName, String rawType, byte[] data) throws Exception {
        if (data.length > MAX_FILE_BYTES) {
            throw new QuotaExceeded("File is larger than 25 MB");
        }
        var name = cleanFilename(rawName);
        var contentType = cleanContentType(rawType);
        long size = data.length;
        checkRoom(user, size);
        var id = UUID.randomUUID();
        String storageKey = objectStorage.isConfigured() ? storageKeyFor(id, name) : null;
        if (storageKey != null) objectStorage.put(storageKey, contentType, data);
        try {
            database.write("blade/files/upload", Optional.of(user), () -> {
                insertRow(Database.CURRENT.get().connection, id, Optional.of(user.id()), name, contentType, size,
                        storageKey == null ? data : EMPTY_BYTES, storageKey, false);
                checkOwnUse(user, 0);
                return null;
            });
        } catch (Throwable t) {
            deleteObjectQuietly(storageKey);
            throw t;
        }
        return id;
    }

    /**
     * Reserves a {@code blade_file} metadata row and returns a SigV4 presigned PUT URL so the client can upload
     * directly to S3/R2 without buffering bytes in Java memory.
     */
    public Map<String, Object> presign(User user, Map<String, Object> body) throws Exception {
        if (!objectStorage.isConfigured()) {
            throw new Problem("Presigned uploads are only available when S3/R2 object storage is configured "
                    + "(set S3_ENDPOINT, S3_BUCKET, S3_ACCESS_KEY_ID, and S3_SECRET_ACCESS_KEY).");
        }
        for (var key : body.keySet()) {
            if (!PRESIGN_FIELDS.contains(key)) {
                throw Problems.of("Unknown field '" + key + "'", Optional.of(key));
            }
        }
        if (!(body.get("name") instanceof String rawName) || rawName.isBlank()) {
            throw Problem.at("name", "Filename is required");
        }
        String rawType = null;
        if (body.containsKey("type") && body.get("type") != null) {
            if (!(body.get("type") instanceof String s)) {
                throw Problem.at("type", "Content type must be text");
            }
            rawType = s;
        }
        long size = parseSize(body.get("size"));
        if (size > MAX_PRESIGN_FILE_BYTES) {
            throw new QuotaExceeded("File is larger than 5 GB");
        }
        var name = cleanFilename(rawName);
        var contentType = cleanContentType(rawType);
        checkRoom(user, size);
        var id = UUID.randomUUID();
        String storageKey = storageKeyFor(id, name);
        database.write("blade/files/presign", Optional.of(user), () -> {
            insertRow(Database.CURRENT.get().connection, id, Optional.of(user.id()), name, contentType, size, EMPTY_BYTES, storageKey, false);
            checkOwnUse(user, 0);
            return null;
        });
        String uploadUrl = objectStorage.presignPut(storageKey, contentType, size, PRESIGN_PUT_TTL);
        String downloadUrl = objectStorage.presignGet(storageKey, Duration.ofSeconds(SIGNED_URL_TTL_SECONDS));
        return JsonCodec.object(
                "id", id.toString(),
                "uploadUrl", uploadUrl,
                "method", "PUT",
                "headers", JsonCodec.object("Content-Type", contentType, "Content-Length", Long.toString(size)),
                "url", downloadUrl);
    }

    private static long parseSize(Object raw) {
        if (raw == null) throw Problem.at("size", "File size is required");
        long size;
        if (raw instanceof BigDecimal bd) {
            try {
                size = bd.longValueExact();
            } catch (ArithmeticException e) {
                throw Problem.at("size", "File size must be a whole number");
            }
        } else if (raw instanceof Integer || raw instanceof Long) {
            size = ((Number) raw).longValue();
        } else {
            throw Problem.at("size", "File size must be a whole number");
        }
        if (size < 0) throw Problem.at("size", "File size must not be negative");
        return size;
    }

    /** Stores an in-memory Upload.of(...) inside an active transaction or statement, returning its UUID. */
    public UUID ensureStored(Upload upload, Optional<User> owner) {
        UUID existing = Bridge.uploadId(upload);
        if (existing != null) return existing;
        byte[] data = upload.bytes();
        if (data.length > MAX_FILE_BYTES) throw new Problem("File is larger than 25 MB");
        boolean isPublic = Bridge.uploadIsPublic(upload);
        var id = UUID.randomUUID();
        boolean useS3 = objectStorage.isConfigured();
        String storageKey = useS3 ? storageKeyFor(id, upload.name()) : null;
        byte[] dbBytes = useS3 ? EMPTY_BYTES : data;
        if (useS3) {
            objectStorage.put(storageKey, upload.type(), data);
        }
        try {
            if (Database.CURRENT.isBound()) {
                var tx = Database.CURRENT.get();
                Optional<Long> ownerId = owner.or(() -> tx.caller).map(User::id);
                insertRow(tx.connection, id, ownerId, upload.name(), upload.type(), data.length, dbBytes, storageKey, isPublic);
            } else {
                database.statement(() -> {
                    insertRow(Database.CURRENT.get().connection, id, owner.map(User::id), upload.name(), upload.type(), data.length, dbBytes, storageKey, isPublic);
                    return null;
                });
            }
            Bridge.uploadMarkStored(upload, id, database);
            return id;
        } catch (RuntimeException e) {
            if (useS3) deleteObjectQuietly(storageKey);
            throw e;
        } catch (Exception e) {
            if (useS3) deleteObjectQuietly(storageKey);
            throw new IllegalStateException("Cannot store upload: " + e.getMessage(), e);
        }
    }

    /**
     * Refuses a file that does not fit, before its bytes are read or stored. It reads the counts of blade_file_usage
     * outside any write, so the shared limits can be passed by the uploads that are under way at the same moment;
     * the limit of one person is checked again inside the write.
     */
    public void checkRoom(User user, long addedBytes) throws Exception {
        long totalLimit = Math.max(0L, settings.bladeLong("filesGb", 10L)) * 1024L * 1024L * 1024L;
        database.statement(() -> {
            checkQuotas(user, addedBytes, totalLimit);
            return null;
        });
    }

    private void checkQuotas(User user, long addedBytes, long totalLimit) {
        long totalUsed = Sql.list(Long.class, "select coalesce(sum(bytes), 0)::bigint from blade_file_usage").getFirst();
        if (totalUsed + addedBytes > totalLimit) {
            throw new QuotaExceeded("Total file storage limit (" + settings.bladeLong("filesGb", 10L) + " GB) reached.");
        }
        if (Bridge.isGuest(user)) {
            long guestUsed = Sql.list(Long.class, """
                    select coalesce(sum(f.bytes), 0)::bigint from blade_file_usage f
                    join blade_user u on u.id = f.owner where u.guest""").getFirst();
            if (guestUsed + addedBytes > GUEST_TOTAL_LIMIT_BYTES) {
                throw new QuotaExceeded("Guest file storage limit (1 GB) reached. Sign up to upload more.");
            }
            return;
        }
        checkOwnUse(user, addedBytes);
    }

    /** Reads only the row of this person, so uploads of different people do not collide in their writes. */
    private static void checkOwnUse(User user, long addedBytes) {
        if (Bridge.isGuest(user) || user.admin()) return;
        boolean verified = Sql.list(Boolean.class, "select email_verified from blade_user where id = ?", user.id())
                .stream().findFirst().orElse(false);
        long userLimit = verified ? USER_LIMIT_BYTES : UNVERIFIED_USER_LIMIT_BYTES;
        long userUsed = Sql.list(Long.class, "select coalesce(sum(bytes), 0)::bigint from blade_file_usage where owner = ?", user.id()).getFirst();
        if (userUsed + addedBytes > userLimit) {
            String label = verified ? "1 GB" : "50 MB (verify your email for 1 GB)";
            throw new QuotaExceeded("Your file storage limit (" + label + ") has been reached.");
        }
    }

    private static void insertRow(Connection conn, UUID id, Optional<Long> owner, String name, String contentType,
                                  long size, byte[] data, String storageKey, boolean isPublic) throws SQLException {
        if (Database.CURRENT.isBound()) {
            var tx = Database.CURRENT.get();
            var begin = tx.begin;
            tx.begin = java.util.List.of();
            for (var stmtSql : begin) Database.execute(conn, stmtSql);
        }
        try (var stmt = conn.prepareStatement(
                "insert into blade_file(id, owner, name, content_type, size, data, storage_key, is_public) values(?::uuid, ?, ?, ?, ?, ?, ?, ?)")) {
            stmt.setString(1, id.toString());
            if (owner.isPresent()) stmt.setLong(2, owner.get());
            else stmt.setNull(2, java.sql.Types.BIGINT);
            stmt.setString(3, name);
            stmt.setString(4, contentType);
            stmt.setLong(5, size);
            stmt.setBytes(6, data);
            if (storageKey != null) stmt.setString(7, storageKey);
            else stmt.setNull(7, java.sql.Types.VARCHAR);
            stmt.setBoolean(8, isPublic);
            stmt.executeUpdate();
        }
    }

    /** Resolves an Upload passed by an HTTP/action caller, verifying that the caller owns the uploaded file. */
    public Upload resolveForCaller(UUID id, Optional<User> caller) {
        var meta = findMeta(id).orElseThrow(() -> new Problem("Unknown file '" + id + "'"));
        if (caller.isEmpty() || meta.owner.isEmpty() || meta.owner.get() != caller.get().id()) {
            throw Problem.forbidden("You can only pass files you uploaded.");
        }
        return Bridge.newUpload(meta.id, meta.name, meta.contentType, meta.size, meta.isPublic, null, database);
    }

    /** Resolves an Upload from a database uuid column or recorded step without re-checking caller ownership. */
    public Upload loadMetadata(UUID id) {
        var meta = findMeta(id).orElseThrow(() -> new IllegalStateException("File '" + id + "' is missing from blade_file"));
        return Bridge.newUpload(meta.id, meta.name, meta.contentType, meta.size, meta.isPublic, null, database);
    }

    private Optional<FileMeta> findMeta(UUID id) {
        try {
            if (Database.CURRENT.isBound()) {
                return Sql.list(FileMeta.class,
                        "select id, owner, name, content_type, size, storage_key, is_public from blade_file where id = ?::uuid",
                        id.toString()).stream().findFirst();
            }
            return database.statement(() -> Sql.list(FileMeta.class,
                    "select id, owner, name, content_type, size, storage_key, is_public from blade_file where id = ?::uuid",
                    id.toString()).stream().findFirst());
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("Cannot load file metadata: " + e.getMessage(), e);
        }
    }

    /** Marks a stored file public in the current write transaction if one is active. */
    public static void markPublic(UUID id) {
        if (id == null) return;
        if (Database.CURRENT.isBound() && !Database.CURRENT.get().readOnly) {
            Sql.run("update blade_file set is_public = true where id = ?::uuid", id.toString());
        }
    }

    /**
     * Deletes a stored file inside the current write transaction so deletion commits or rolls back with the caller's SQL.
     * When backed by S3/R2, deletes the remote object in a post-commit hook (logging warnings on failure without rolling back).
     */
    public static void delete(UUID id) {
        if (!Database.CURRENT.isBound() || Database.CURRENT.get().readOnly) {
            throw new IllegalStateException("Upload.delete() works in a @Write without Job, and in a method called through job.save");
        }
        if (id == null) return;
        var tx = Database.CURRENT.get();
        var deleted = Sql.list(DeletedKey.class, "delete from blade_file where id = ?::uuid returning storage_key", id.toString());
        for (var row : deleted) {
            if (row.storageKey().isPresent() && !row.storageKey().get().isBlank()) {
                String key = row.storageKey().get();
                FilesStore store = tx.database.service(FilesStore.class);
                if (store != null) {
                    tx.afterCommit.add(() -> store.deleteObjectQuietly(key));
                }
            }
        }
    }

    void deleteObjectQuietly(String storageKey) {
        if (storageKey == null || storageKey.isBlank() || !objectStorage.isConfigured()) return;
        try {
            objectStorage.delete(storageKey);
        } catch (Exception e) {
            Logs.LOG.log(Level.WARNING, "Failed to delete object storage key ''{0}'' after commit: {1}", storageKey, e.getMessage());
        }
    }

    public static byte[] loadBytes(UUID id, Database fallbackDb) {
        try {
            if (Database.CURRENT.isBound()) {
                var tx = Database.CURRENT.get();
                return readBytes(tx.database, tx.connection, id);
            }
            Database db = Database.READABLE.isBound() ? Database.READABLE.get() : fallbackDb;
            if (db == null) throw new IllegalStateException("Cannot read Upload bytes without an active database");
            return db.statement(() -> readBytes(db, Database.CURRENT.get().connection, id));
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("Cannot load file bytes: " + e.getMessage(), e);
        }
    }

    private static byte[] readBytes(Database db, Connection conn, UUID id) throws SQLException {
        if (Database.CURRENT.isBound()) {
            var tx = Database.CURRENT.get();
            var begin = tx.begin;
            tx.begin = java.util.List.of();
            for (var stmtSql : begin) Database.execute(conn, stmtSql);
        }
        try (var stmt = conn.prepareStatement("select data, storage_key from blade_file where id = ?::uuid")) {
            stmt.setString(1, id.toString());
            try (var rs = stmt.executeQuery()) {
                if (!rs.next()) throw new IllegalStateException("File '" + id + "' is missing from blade_file");
                String storageKey = rs.getString(2);
                if (storageKey != null && !storageKey.isBlank()) {
                    FilesStore store = db.service(FilesStore.class);
                    if (store == null) throw new IllegalStateException("Cannot read object storage file '" + id + "' without FilesStore");
                    return store.objectStorage().get(storageKey);
                }
                byte[] bytes = rs.getBytes(1);
                return bytes == null ? EMPTY_BYTES : bytes;
            }
        }
    }

    /**
     * Produces the JSON representation of an Upload in an action response:
     * long-lived {@code S3_PUBLIC_URL} when public and configured, SigV4 presigned GET when in S3/R2,
     * or a 1-hour Blade HMAC-signed URL when stored in Postgres.
     */
    public Map<String, Object> toSignedJson(Upload upload) {
        UUID id = ensureStored(upload, Uploads.CALLER.isBound() ? Uploads.CALLER.get() : Optional.empty());
        var meta = findMeta(id).orElse(null);
        boolean isPublic = Bridge.uploadIsPublic(upload) || (meta != null && meta.isPublic());
        String storageKey = meta != null ? meta.storageKey().orElse(null) : null;
        String url = downloadUrl(id, storageKey, isPublic);
        return JsonCodec.object(
                "id", id.toString(),
                "name", upload.name(),
                "type", upload.type(),
                "size", upload.size(),
                "url", url);
    }

    private String downloadUrl(UUID id, String storageKey, boolean isPublic) {
        if (storageKey != null && !storageKey.isBlank() && objectStorage.isConfigured()) {
            if (isPublic) {
                var pub = objectStorage.publicUrl(storageKey);
                if (pub.isPresent()) return pub.get();
            }
            return objectStorage.presignGet(storageKey, Duration.ofSeconds(SIGNED_URL_TTL_SECONDS));
        }
        long exp = currentEpochSecond() + SIGNED_URL_TTL_SECONDS;
        String sig = crypto.sign(signaturePayload(id, exp));
        return "/api/blade/files/" + id + "?exp=" + exp + "&sig=" + sig;
    }

    /** Verifies a signed download link and loads the file bytes. */
    public Download verifyAndDownload(UUID id, String expParam, String sigParam) throws Exception {
        if (expParam == null || sigParam == null || !expParam.matches("[0-9]{1,18}")) {
            throw Problem.forbidden("This download link is invalid or has expired.");
        }
        long exp = Long.parseLong(expParam);
        if (!crypto.verifySignature(signaturePayload(id, exp), sigParam)) {
            throw Problem.forbidden("This download link is invalid or has expired.");
        }
        long now = currentEpochSecond();
        if (now > exp) {
            throw Problem.forbidden("This download link has expired.");
        }
        return database.statement(() -> {
            var conn = Database.CURRENT.get().connection;
            try (var stmt = conn.prepareStatement("select name, content_type, data, storage_key from blade_file where id = ?::uuid")) {
                stmt.setString(1, id.toString());
                try (var rs = stmt.executeQuery()) {
                    if (!rs.next()) throw Problem.notFound("There is no file " + id);
                    String name = rs.getString(1);
                    String contentType = rs.getString(2);
                    String storageKey = rs.getString(4);
                    if (storageKey != null && !storageKey.isBlank()) {
                        try {
                            return new Download(name, contentType, objectStorage.get(storageKey));
                        } catch (ObjectStorage.NotFound e) {
                            throw Problem.notFound("There is no file " + id);
                        }
                    }
                    byte[] bytes = rs.getBytes(3);
                    return new Download(name, contentType, bytes == null ? EMPTY_BYTES : bytes);
                }
            }
        });
    }

    static String storageKeyFor(UUID id, String filename) {
        return "files/" + id + "/" + safeKeySegment(filename);
    }

    private static String safeKeySegment(String filename) {
        String clean = cleanFilename(filename);
        var sb = new StringBuilder(clean.length());
        for (int i = 0; i < clean.length(); i++) {
            char c = clean.charAt(i);
            if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '.' || c == '-' || c == '_') {
                sb.append(c);
            } else {
                sb.append('_');
            }
        }
        String sanitized = sb.toString().replaceAll("_+", "_");
        while (sanitized.startsWith(".") || sanitized.startsWith("_")) sanitized = sanitized.substring(1);
        if (sanitized.isEmpty()) return "file";
        return sanitized;
    }

    private long currentEpochSecond() {
        try {
            if (Database.CURRENT.isBound()) {
                return Sql.list(Instant.class, "select now()").getFirst().getEpochSecond();
            }
            return database.statement(() -> Sql.list(Instant.class, "select now()").getFirst().getEpochSecond());
        } catch (Exception e) {
            return Instant.now().getEpochSecond();
        }
    }

    private static String signaturePayload(UUID id, long exp) {
        return "file:" + id + ":" + exp;
    }

    public static String contentDisposition(String contentType, String filename) {
        String disposition = INLINE_TYPES.contains(contentType.toLowerCase(Locale.ROOT)) ? "inline" : "attachment";
        String safe = cleanFilename(filename).replace("\"", "_").replace("\\", "_");
        return disposition + "; filename=\"" + safe + "\"";
    }

    public static String cleanFilename(String raw) {
        if (raw == null || raw.isBlank()) return "file";
        var cleaned = raw.replace('\0', '_').replace('\r', '_').replace('\n', '_');
        int slash = Math.max(cleaned.lastIndexOf('/'), cleaned.lastIndexOf('\\'));
        if (slash >= 0) cleaned = cleaned.substring(slash + 1);
        cleaned = cleaned.strip();
        if (cleaned.isEmpty() || cleaned.equals(".") || cleaned.equals("..")) return "file";
        return cleaned.length() > 255 ? cleaned.substring(0, 255) : cleaned;
    }

    public static String cleanContentType(String raw) {
        if (raw == null || raw.isBlank()) return "application/octet-stream";
        var base = raw.split(";", 2)[0].strip().toLowerCase(Locale.ROOT);
        if (base.isEmpty() || !base.contains("/") || base.indexOf('\r') >= 0 || base.indexOf('\n') >= 0) {
            return "application/octet-stream";
        }
        return base;
    }

}
