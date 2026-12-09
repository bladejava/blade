package dev.bladejava.internal.boot;

import dev.bladejava.Paging;
import dev.bladejava.Problem;
import dev.bladejava.Settings;
import dev.bladejava.internal.data.Database;
import dev.bladejava.internal.data.Paged;
import dev.bladejava.internal.data.Sql;
import dev.bladejava.internal.model.JsonCodec;
import dev.bladejava.internal.model.Types;
import dev.bladejava.internal.run.Execution;
import dev.bladejava.internal.run.FilesStore;
import dev.bladejava.internal.run.Jobs;
import dev.bladejava.internal.run.Mailer;
import dev.bladejava.internal.run.SettingsStore;
import dev.bladejava.internal.spi.Engine;
import java.io.Serializable;
import java.time.Instant;
import java.util.List;
import java.util.OptionalLong;
import java.util.UUID;

/** ServiceLoader implementation of {@link Engine} connecting {@code dev.bladejava} to the internal layers. */
public final class BladeEngine implements Engine {
    @Override
    public void main(String... arguments) {
        BladeRuntime.main(arguments);
    }

    @Override
    public Handle run(Object... instead) {
        return BladeRuntime.run(instead);
    }

    @Override
    public <T> List<T> dbList(Class<T> type, String sql, Object... values) {
        var bound = Database.bind(sql, values);
        return Sql.list(type, bound.sql(), bound.values());
    }

    @Override
    public <T> T dbOne(Class<T> type, String sql, Object... values) {
        var bound = Database.bind(sql, values);
        var rows = Sql.list(type, bound.sql(), bound.values());
        if (rows.isEmpty()) throw Problem.notFound("Not found");
        if (rows.size() > 1) throw new IllegalStateException("Db.one found " + rows.size() + " rows: " + sql);
        return rows.getFirst();
    }

    @Override
    public Object dbPage(Class<?> type, Object paging, String sql, Object... values) {
        return Paged.page(type, (Paging) paging, Database.bind(sql, values));
    }

    @Override
    public Object dbAfter(Class<?> type, Object paging, String sql, Object... values) {
        return Paged.after(type, (Paging) paging, Database.bind(sql, values));
    }

    @Override
    public int dbRun(String sql, Object... values) {
        var bound = Database.bind(sql, values);
        return Sql.run(bound.sql(), bound.values());
    }

    @Override
    public Instant dbNow() {
        return Sql.list(Instant.class, "select now()").getFirst();
    }

    @Override
    public String jsonWrite(Object value) {
        return JsonCodec.print(Types.toJson(value));
    }

    @Override
    public <T> T jsonRead(String text, Class<T> type) {
        return Types.fromForeign(type, JsonCodec.parse(text));
    }

    @Override
    public String jsonPrint(Object tree) {
        return JsonCodec.print(tree);
    }

    @Override
    public void mailSend(String to, String subject, String text, Object... args) {
        Mailer.enqueue(to, subject, text, args);
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T> T settingsGet(Class<T> type) {
        return (T) SettingsStore.current((Class<? extends Settings>) type);
    }

    @Override
    public void jobSay(String key, Object value) {
        Jobs.sayInTransaction(key, value);
    }

    @Override
    public void jobShow(String text) {
        Execution.show(text);
    }

    @Override
    public void jobStart(String key, OptionalLong userId, Serializable method, List<Object> arguments) {
        Jobs.startInTransaction(key, userId, method, arguments);
    }

    @Override
    public int maxFileBytes() {
        return FilesStore.MAX_FILE_BYTES;
    }

    @Override
    public String cleanFilename(String raw) {
        return FilesStore.cleanFilename(raw);
    }

    @Override
    public String cleanContentType(String raw) {
        return FilesStore.cleanContentType(raw);
    }

    @Override
    public byte[] loadUploadBytes(UUID id, Object fallbackDb) {
        return FilesStore.loadBytes(id, (Database) fallbackDb);
    }

    @Override
    public void markUploadPublic(UUID id) {
        FilesStore.markPublic(id);
    }

    @Override
    public void deleteUpload(UUID id) {
        FilesStore.delete(id);
    }
}
