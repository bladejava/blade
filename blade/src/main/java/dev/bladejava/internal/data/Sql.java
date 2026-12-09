package dev.bladejava.internal.data;

import dev.bladejava.Db;
import dev.bladejava.Job;
import dev.bladejava.Read;
import dev.bladejava.Write;
import dev.bladejava.internal.model.Logs;
import dev.bladejava.internal.model.Telemetry;
import dev.bladejava.internal.model.Types;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/** Runs SQL in the transaction that the work on this thread belongs to, and turns rows into values. */
public final class Sql {
    private Sql() {}

    private interface Work<T> {
        public T with(PreparedStatement statement) throws SQLException;
    }

    public static <T> List<T> list(Class<T> type, String sql, Object... values) {
        return prepare(sql, values, statement -> {
            try (var rows = statement.getResultSet()) {
                if (rows == null) throw new SQLException("This returns no rows. Use Db.run");
                var reader = new Types.Rows<>(type, names(rows));
                var list = new ArrayList<T>();
                while (rows.next()) list.add(reader.read(rows));
                return list;
            }
        });
    }

    /** How many rows it changed. */
    public static int run(String sql, Object... values) {
        return prepare(sql, values, statement -> {
            if (statement.getUpdateCount() < 0) throw new SQLException("This returns rows. Use Db.list or Db.one");
            return statement.getUpdateCount();
        });
    }

    private static <T> T prepare(String sql, Object[] values, Work<T> work) {
        if (!Database.CURRENT.isBound()) return readInStep(sql, values, work);
        var transaction = Database.CURRENT.get();
        // Convert parameters before taking transaction.begin so an in-memory Upload.of(...) can flush tx.begin first.
        var bound = new String[values.length];
        for (int i = 0; i < values.length; i++) bound[i] = Types.toColumn(values[i]);
        var begin = transaction.begin;
        transaction.begin = List.of();
        var span = Telemetry.startSql(transaction.database.telemetry(), sql);
        long startNanos = System.nanoTime();
        boolean ok = false;
        try (var statement = transaction.connection.prepareStatement(begin.isEmpty() ? sql : String.join("; ", begin) + "; " + sql)) {
            for (int i = 0; i < bound.length; i++) statement.setString(i + 1, bound[i]);
            statement.execute();
            for (int i = 0; i < begin.size(); i++) statement.getMoreResults();
            T result = work.with(statement);
            ok = true;
            return result;
        } catch (SQLException e) {
            if (transaction.failure == null) transaction.failure = e;
            throw transaction.database.refusal(e, sql);
        } finally {
            long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L;
            if (elapsedMs >= transaction.database.slowSqlMs()) {
                Logs.slowSql(transaction.database.online(), sql, elapsedMs);
            }
            if (span != null) {
                if (!ok) span.error();
                span.end();
            }
        }
    }

    private static <T> T readInStep(String sql, Object[] values, Work<T> work) {
        if (!Database.READABLE.isBound()) {
            throw new IllegalStateException("The database can be used in a @Read, in a @Write without Job, and in a method called "
                    + "through job.save, as in job.save(this::method, argument). A job starts again from the top after "
                    + "a restart, so what its body read here could be different.");
        }
        try {
            return Database.READABLE.get().read(() -> prepare(sql, values, work));
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e.getMessage() + " in: " + sql, e);
        }
    }

    private static List<String> names(ResultSet rows) throws SQLException {
        var names = new ArrayList<String>();
        for (int i = 1; i <= rows.getMetaData().getColumnCount(); i++) names.add(rows.getMetaData().getColumnLabel(i));
        return names;
    }
}
