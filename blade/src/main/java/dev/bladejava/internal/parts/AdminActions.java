package dev.bladejava.internal.parts;

import dev.bladejava.Json;
import dev.bladejava.Read;
import dev.bladejava.User;
import dev.bladejava.Who;
import dev.bladejava.Write;
import dev.bladejava.internal.model.Action;
import dev.bladejava.internal.model.Bridge;
import dev.bladejava.internal.model.InPerson;
import dev.bladejava.internal.run.BladeApp;
import dev.bladejava.internal.run.UsageStats;
import dev.bladejava.internal.run.Users;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

/** Blade's built-in actions for admin management, settings, tables, mail, errors, jobs, and questions. */
public final class AdminActions {
    public record SettingField(String name, String envName, String type, boolean optional, boolean secret,
                               boolean hasValue, boolean lockedByEnv, boolean unreadable,
                               Optional<Json> value, Optional<String> error, Optional<List<String>> options) {}

    public record SettingGroup(String name, boolean builtIn, long version, List<String> missing,
                               boolean unreadable, List<SettingField> fields) {}

    public record SettingsView(List<SettingGroup> settings) {}

    public record SettingAuditEntry(long id, String setting, String field, String actor, boolean secret, String changedAt) {}

    public record SettingsAuditView(List<SettingAuditEntry> audit) {}

    public record AdminUser(long id, String name, String email, boolean admin, boolean blocked,
                            List<String> roles, boolean totpEnabled, String createdAt) {}

    public record UsersView(List<AdminUser> users, List<String> roles) {}

    public record CreatedLink(String token, String url) {}

    public record TableSummary(String name, long rows) {}

    public record TablesView(List<TableSummary> tables) {}

    public record TableRows(String table, List<String> columns, List<Map<String, Optional<String>>> rows, long total) {}

    public record ActionInfo(String name, String about, String method, String path, String who, String role,
                             boolean write, boolean job, Json schema) {}

    public record ActionsView(List<ActionInfo> actions) {}

    public record MailEntry(long id, String to, String subject, String plain, String html, String state,
                            int tries, Optional<String> lastError, String createdAt, Optional<String> sentAt) {}

    public record MailView(List<MailEntry> mail, boolean smtpConfigured) {}

    public record ErrorEntry(String place, String source, String message, long count, String firstSeen, String lastSeen) {}

    public record ErrorsView(List<ErrorEntry> errors) {}

    public record UsageView(UsageStats.DailySummary today, UsageStats.DailySummary daily) {}

    public record JobsView(List<Json> jobs) {}

    public record QuestionsView(List<Json> questions) {}

    private final BladeApp blade;

    public AdminActions(BladeApp blade) {
        this.blade = blade;
    }

    static Stream<Action> actionsOf(AdminActions target) {
        return Arrays.stream(AdminActions.class.getDeclaredMethods())
                .filter(method -> method.isAnnotationPresent(Read.class) || method.isAnnotationPresent(Write.class))
                .map(method -> Action.of(target, method));
    }

    // ---- Settings

    @InPerson @Read(value = Who.ADMIN, path = "/api/blade/settings")
    SettingsView settings() {
        return new SettingsView(blade.settings.describeAll().stream().map(AdminActions::toSettingGroup).toList());
    }

    @InPerson @Read(value = Who.ADMIN, path = "/api/blade/settings/audit")
    SettingsAuditView settingsAudit() throws Exception {
        return new SettingsAuditView(blade.settings.auditLog(100).stream().map(m -> new SettingAuditEntry(
                asLong(m.get("id")),
                asString(m.get("setting")),
                asString(m.get("field")),
                asString(m.get("actor")),
                Boolean.TRUE.equals(m.get("secret")),
                asString(m.get("changedAt")))).toList());
    }

    @InPerson @Write(value = Who.ADMIN, path = "/api/blade/settings/{name}")
    SettingGroup saveSettings(User me, String name, long version, Map<String, Optional<Json>> values) throws Exception {
        var submitted = new LinkedHashMap<String, Object>();
        values.forEach((k, v) -> submitted.put(k, v.map(Bridge::jsonTree).orElse(null)));
        return toSettingGroup(blade.settings.save(name, version, submitted, me));
    }

    // ---- Users, Roles, Invites, Password Resets

    @InPerson @Read(value = Who.ADMIN, path = "/api/blade/admin/users")
    UsersView users() {
        var list = Users.listAllUsers().stream().map(m -> new AdminUser(
                asLong(m.get("id")),
                asString(m.get("name")),
                asString(m.get("email")),
                Boolean.TRUE.equals(m.get("admin")),
                Boolean.TRUE.equals(m.get("blocked")),
                asStringList(m.get("roles")),
                Boolean.TRUE.equals(m.get("totpEnabled")),
                asString(m.get("createdAt")))).toList();
        return new UsersView(list, List.copyOf(blade.roles));
    }

    @InPerson @Write(value = Who.ADMIN, path = "/api/blade/admin/invites")
    CreatedLink createInvite(User me) {
        var token = Users.createInviteLink(me);
        return new CreatedLink(token, "/blade/login?invite=" + token);
    }

    @InPerson @Write(value = Who.ADMIN, path = "/api/blade/admin/users/{userId}/roles")
    void setUserRoles(long userId, List<String> roles) {
        Users.setRoles(userId, roles);
    }

    @InPerson @Write(value = Who.ADMIN, path = "/api/blade/admin/users/{userId}/block")
    void blockUser(User me, long userId, boolean blocked) {
        Users.setBlocked(userId, blocked, me);
    }

    @InPerson @Write(value = Who.ADMIN, path = "/api/blade/admin/users/{userId}/reset")
    CreatedLink createResetLink(User me, long userId) {
        var token = Users.createPasswordResetLink(userId, me);
        return new CreatedLink(token, "/blade/reset/" + token);
    }

    // ---- Tables, Actions, Mail, Errors

    @InPerson @Read(value = Who.ADMIN, path = "/api/blade/admin/tables")
    TablesView tables() throws Exception {
        var list = blade.listUserTables().stream()
                .map(m -> new TableSummary(asString(m.get("name")), asLong(m.get("rows"))))
                .toList();
        return new TablesView(list);
    }

    @InPerson @Read(value = Who.ADMIN, path = "/api/blade/admin/tables/{table}")
    @SuppressWarnings("unchecked")
    TableRows tableRows(String table, Optional<Integer> limit, Optional<Integer> offset) throws Exception {
        var data = blade.readUserTable(table, limit.orElse(50), offset.orElse(0));
        var columns = asStringList(data.get("columns"));
        var rawRows = (List<Map<String, Object>>) data.get("rows");
        var rows = rawRows.stream().map(raw -> {
            var row = new LinkedHashMap<String, Optional<String>>();
            raw.forEach((k, v) -> row.put(k, Optional.ofNullable(v == null ? null : v.toString())));
            return (Map<String, Optional<String>>) row;
        }).toList();
        return new TableRows(asString(data.get("table")), columns, rows, asLong(data.get("total")));
    }

    @InPerson @Read(value = Who.ADMIN, path = "/api/blade/admin/actions")
    ActionsView actions() {
        var list = blade.actions.values().stream()
                .filter(a -> !a.isWebhook())
                .map(a -> new ActionInfo(
                        a.name(),
                        a.about(),
                        a.route().method(),
                        a.route().template(),
                        a.who().name(),
                        a.role(),
                        a.write(),
                        a.isJob(),
                        Bridge.newJson(a.fields().schema())))
                .toList();
        return new ActionsView(list);
    }

    @InPerson @Read(value = Who.ADMIN, path = "/api/blade/admin/mail")
    MailView mail() throws Exception {
        var list = blade.mailer.listRecent(100).stream().map(m -> new MailEntry(
                asLong(m.get("id")),
                asString(m.get("to")),
                asString(m.get("subject")),
                asString(m.get("plain")),
                asString(m.get("html")),
                asString(m.get("state")),
                ((Number) m.get("tries")).intValue(),
                Optional.ofNullable((String) m.get("lastError")),
                asString(m.get("createdAt")),
                Optional.ofNullable((String) m.get("sentAt")))).toList();
        return new MailView(list, blade.mailer.isConfigured());
    }

    @InPerson @Read(value = Who.ADMIN, path = "/api/blade/admin/errors")
    ErrorsView errors() throws Exception {
        var list = blade.listErrors(100).stream().map(m -> new ErrorEntry(
                asString(m.get("place")),
                asString(m.get("source")),
                asString(m.get("message")),
                asLong(m.get("count")),
                asString(m.get("firstSeen")),
                asString(m.get("lastSeen")))).toList();
        return new ErrorsView(list);
    }

    @InPerson @Read(value = Who.ADMIN, path = "GET /api/blade/admin/usage")
    UsageView usage() throws Exception {
        return new UsageView(blade.todayUsage(), blade.dailyUsage());
    }

    // ---- Jobs & Questions

    @InPerson @Read(value = Who.ANY_USER, path = "/api/blade/jobs")
    JobsView jobs(User me) throws Exception {
        return new JobsView(blade.jobs.list(me).stream().map(Bridge::newJson).toList());
    }

    @InPerson @Read(value = Who.ANY_USER, path = "/api/blade/questions")
    QuestionsView questions(User me) throws Exception {
        return new QuestionsView(blade.jobs.questions(me).stream().map(Bridge::newJson).toList());
    }

    // ---- Mapping Helpers

    @SuppressWarnings("unchecked")
    private static SettingGroup toSettingGroup(Map<String, Object> m) {
        var rawFields = (List<Map<String, Object>>) m.get("fields");
        var fields = rawFields.stream().map(f -> new SettingField(
                asString(f.get("name")),
                asString(f.get("envName")),
                asString(f.get("type")),
                Boolean.TRUE.equals(f.get("optional")),
                Boolean.TRUE.equals(f.get("secret")),
                Boolean.TRUE.equals(f.get("hasValue")),
                Boolean.TRUE.equals(f.get("lockedByEnv")),
                Boolean.TRUE.equals(f.get("unreadable")),
                Optional.ofNullable(f.get("value")).map(Bridge::newJson),
                Optional.ofNullable((String) f.get("error")),
                f.get("options") instanceof List<?> ? Optional.of(asStringList(f.get("options"))) : Optional.empty())).toList();
        return new SettingGroup(
                asString(m.get("name")),
                Boolean.TRUE.equals(m.get("builtIn")),
                asLong(m.get("version")),
                asStringList(m.get("missing")),
                Boolean.TRUE.equals(m.get("unreadable")),
                fields);
    }

    private static String asString(Object v) {
        return v == null ? "" : v.toString();
    }

    private static long asLong(Object v) {
        return ((Number) v).longValue();
    }

    private static List<String> asStringList(Object v) {
        if (!(v instanceof List<?> list)) return List.of();
        return list.stream().map(Object::toString).toList();
    }
}
