package dev.bladejava;

import dev.bladejava.internal.spi.Engine;
import java.time.Instant;
import java.util.List;

/**
 * The program's tables, in plain SQL. The text is a constant, and every statement is checked against the tables at startup.
 * Values go in as {@code ?}. A record is filled by name: {@code starts_at} becomes {@code startsAt}.
 */
public final class Db {
    private Db() {}

    /** All rows. A type that is not a record, such as {@code Long.class}, reads a single column. */
    public static <T> List<T> list(Class<T> type, String sql, Object... values) {
        return Engine.get().dbList(type, sql, values);
    }

    /** The only row. Having none is Problem.notFound, so the caller is told with status 404. */
    public static <T> T one(Class<T> type, String sql, Object... values) {
        return Engine.get().dbOne(type, sql, values);
    }

    /**
     * One page of the rows, and how many there are in all, counted with the same SQL. The SQL ends with an order by and
     * has no limit or offset: Blade adds them.
     */
    @SuppressWarnings("unchecked")
    public static <T> Page<T> page(Class<T> type, Paging paging, String sql, Object... values) {
        return (Page<T>) Engine.get().dbPage(type, paging, sql, values);
    }

    /**
     * The rows after the cursor of the paging, for a list that is read on and on, such as messages. It neither counts nor
     * skips rows, so each page takes as long as the first. The order by names columns the SQL returns, all asc or all
     * desc, and ends with one that has a unique index, such as id.
     */
    @SuppressWarnings("unchecked")
    public static <T> Slice<T> after(Class<T> type, Paging paging, String sql, Object... values) {
        return (Slice<T>) Engine.get().dbAfter(type, paging, sql, values);
    }

    /** Runs an insert, update or delete and returns how many rows it changed. */
    public static int run(String sql, Object... values) {
        return Engine.get().dbRun(sql, values);
    }

    /** The time of this transaction, the same as {@code now()} in its SQL, which tests can move. */
    public static Instant now() {
        return Engine.get().dbNow();
    }
}
