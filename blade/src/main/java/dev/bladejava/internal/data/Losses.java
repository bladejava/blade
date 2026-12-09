package dev.bladejava.internal.data;

import dev.bladejava.Blade;
import dev.bladejava.internal.model.JsonCodec;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.postgresql.core.NativeQuery;
import org.postgresql.core.Parser;

/**
 * Runs a file of db/ and finds the data it destroys. Postgres is asked, not the text: its plan says whether an update or delete chooses rows, and
 * its catalog and counters say what a statement did, also one that hides its SQL in a function. The caller undoes the file.
 */
public final class Losses {
    private static final Set<String> HAVE_PLANS = Set.of("with", "select", "insert", "update", "delete", "merge", "create", "execute");
    private static final Set<String> REWRITE = Set.of("alter", "cluster"); // give a table new storage with the same rows in it
    private static final Pattern TRANSACTION = Pattern.compile("(begin|start|commit|end|rollback|abort|savepoint|release|prepare transaction)\\b.*",
            Pattern.DOTALL);

    /** The type of a column, and its place in the catalog, which is another one after each change of the column. */
    private record Column(String name, String quoted, String type, String place, boolean dropped, boolean needsValue) {}

    private record Table(String name, String root, String quoted, long storage, long changed, boolean cascades, Map<Integer, Column> columns) {}

    /** Rows or values that are gone if there were any before, in this part of a select. */
    private record Loss(String what, String from, boolean values) {}

    private final Connection connection;
    private final Set<Long> existing; // what came later holds nothing of value yet

    public Losses(Connection connection) throws SQLException {
        this.connection = connection;
        existing = Set.copyOf(tables().keySet());
    }

    public static boolean endsTransaction(String file) throws SQLException {
        return statements(file).stream().anyMatch(statement -> TRANSACTION.matcher(plain(statement)).matches());
    }

    /** With the same parser that splits the text when the driver runs it. */
    private static List<String> statements(String file) throws SQLException {
        return Parser.parseJdbcSql(file, true, false, true, false, false).stream().map(query -> ((NativeQuery) query).nativeSql).toList();
    }

    private static String plain(String statement) {
        return Query.withoutTexts(statement).strip().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    /** Runs all of it, to find all that is lost. */
    public List<String> run(String file) throws SQLException {
        var lost = new ArrayList<String>();
        if (existing.isEmpty()) Database.execute(connection, file);
        else for (var statement : statements(file)) lost.addAll(runOne(statement));
        return lost;
    }

    private List<String> runOne(String statement) throws SQLException {
        var verb = plain(statement).split("\\W", 2)[0];
        var before = tables();
        before.keySet().retainAll(existing);
        var savepoint = connection.setSavepoint();
        var writes = new ArrayList<Map<?, ?>>();
        if (HAVE_PLANS.contains(verb)) {
            try {
                findWrites(JsonCodec.parse(explain(statement)), writes);
            } catch (SQLException e) { // create table and others have none
                if ("55P03".equals(e.getSQLState())) throw e;
                connection.rollback(savepoint);
            }
        }
        Database.execute(connection, statement);
        var after = tables();
        var losses = new ArrayList<Loss>();
        var lost = new ArrayList<String>();
        var written = new HashSet<String>();
        for (var write : writes) {
            targets(write).forEach(target -> written.add(name(target)));
            before.values().stream().filter(table -> table.name.equals(name(write)) && !choosesRows(write)).forEach(table -> losses.add(new Loss(
                    switch ((String) write.get("Operation")) {
                        case "Delete" -> "delete without where from ";
                        case "Update" -> "update without where of ";
                        default -> "merge without a condition into ";
                    } + table.name, table.quoted, false)));
        }
        before.forEach((id, old) -> {
            var now = after.get(id);
            if (now == null) losses.add(new Loss("drop table " + old.name, "only " + old.quoted, false));
            else if (now.storage != old.storage && !REWRITE.contains(verb)) losses.add(new Loss("truncate " + old.name, "only " + old.quoted, false));
            else {
                addColumns(old, now, losses);
                boolean isSeen = written.contains(old.name) || written.contains(old.root) || !written.isEmpty() && old.cascades;
                if (now.changed > old.changed && !isSeen) lost.add(verb + " changes or deletes rows of " + old.name + ", and Blade cannot see which");
            }
        });
        if (!losses.isEmpty()) {
            connection.rollback(savepoint);
            for (var loss : losses) {
                long rows = count(loss.from);
                if (rows > 0) lost.add(loss.what + " loses " + (loss.values ? "the values in " : "") + rows + " rows");
            }
            Database.execute(connection, statement);
        }
        connection.releaseSavepoint(savepoint);
        return lost;
    }

    private static void addColumns(Table old, Table now, List<Loss> losses) {
        old.columns.forEach((number, column) -> {
            var changed = now.columns.get(number);
            if (column.dropped) return;
            var from = "only " + old.quoted + " where " + column.quoted + " is not null";
            boolean isRewritten = now.storage != old.storage && !changed.place.equals(column.place); // using, with the same type
            if (changed.dropped) losses.add(new Loss("drop column " + old.name + "." + column.name, from, true));
            else if (!changed.type.equals(column.type) || isRewritten) losses.add(new Loss("alter column " + old.name + "." + column.name + " type", from, true));
        });
    }

    private long count(String from) throws SQLException {
        try (var statement = connection.createStatement(); var rows = statement.executeQuery("select count(*) from " + from)) {
            rows.next();
            return rows.getLong(1);
        }
    }

    // ---- Plans

    private String explain(String statement) throws SQLException {
        try (var explain = connection.createStatement(); var rows = explain.executeQuery("explain (verbose, format json) " + statement)) {
            rows.next();
            return rows.getString(1);
        }
    }

    /** The updates, deletes and merges anywhere in it, and the inserts that update on a conflict. */
    private static void findWrites(Object plan, List<Map<?, ?>> writes) {
        if (plan instanceof Collection<?> list) list.forEach(one -> findWrites(one, writes));
        if (!(plan instanceof Map<?, ?> node)) return;
        if ("ModifyTable".equals(node.get("Node Type")) && (!"Insert".equals(node.get("Operation")) || "UPDATE".equals(node.get("Conflict Resolution")))) {
            writes.add(node);
        }
        node.values().forEach(value -> findWrites(value, writes));
    }

    /** The table that is named, and the partitions or children of it that are written. */
    private static Stream<Map<?, ?>> targets(Map<?, ?> write) {
        var children = write.get("Target Tables") instanceof Collection<?> list ? list : List.of();
        return Stream.concat(Stream.of(write), children.stream().map(child -> (Map<?, ?>) child));
    }

    private static String name(Map<?, ?> node) {
        return shown(node.get("Schema") + "." + node.get("Relation Name"));
    }

    /** Without the schema that tables are made in, which is another one in a {@link Scratch}. */
    private static String shown(String name) {
        return name.replaceFirst("^(public|blade_clock)\\.", "");
    }

    /** Whether a condition looks at the rows that are written. One that only looks at other tables holds for all rows or for none. */
    private static boolean choosesRows(Map<?, ?> write) {
        if (write.get("Operation").equals("Insert")) return true;
        var aliases = targets(write).map(target -> (String) target.get("Alias")).toList();
        var mentioned = Pattern.compile("(?<![\\w$\".])(" + String.join("|", aliases.stream()
                .map(alias -> Pattern.quote(alias) + "|" + Pattern.quote('"' + alias.replace("\"", "\"\"") + '"')).toList()) + ")\\.");
        return choosesRows(write, aliases, mentioned);
    }

    private static boolean choosesRows(Map<?, ?> node, List<String> aliases, Pattern mentioned) {
        for (var entry : node.entrySet()) {
            var key = (String) entry.getKey();
            if (!(entry.getValue() instanceof String condition) || !key.endsWith("Cond") && !key.endsWith("Filter")) continue;
            if (key.equals("One-Time Filter") && condition.equals("false")) return true; // no rows at all
            if (!key.equals("One-Time Filter") && aliases.contains(node.get("Alias")) || mentioned.matcher(Query.withoutTexts(condition)).find()) return true;
        }
        var parts = node.get("Plans") instanceof Collection<?> list ? list : List.of();
        return parts.stream().map(part -> (Map<?, ?>) part)
                .filter(part -> !Set.of("InitPlan", "SubPlan").contains(String.valueOf(part.get("Parent Relationship"))))
                .anyMatch(part -> choosesRows(part, aliases, mentioned));
    }

    // ---- Tables

    /** By their id in the catalog, which a new name does not change. */
    private Map<Long, Table> tables() throws SQLException {
        var tables = new TreeMap<Long, Table>();
        try (var statement = connection.createStatement(); var rows = statement.executeQuery("""
                select c.oid::bigint, n.nspname || '.' || c.relname, coalesce((select rn.nspname || '.' || r.relname from pg_class r
                        join pg_namespace rn on rn.oid = r.relnamespace where r.oid = pg_partition_root(c.oid)), ''),
                    format('%I.%I', n.nspname, c.relname), c.relfilenode::bigint,
                    pg_stat_get_xact_tuples_updated(c.oid) + pg_stat_get_xact_tuples_deleted(c.oid),
                    exists (select from pg_constraint f where f.conrelid = c.oid and f.contype = 'f' and (f.confdeltype in ('c', 'n', 'd') or f.confupdtype in ('c', 'n', 'd'))),
                    a.attnum, a.attname, quote_ident(a.attname), a.atttypid || ' ' || a.atttypmod, a.ctid::text, a.attisdropped,
                    a.attnotnull and not a.atthasdef and a.attidentity = ''
                from pg_class c join pg_namespace n on n.oid = c.relnamespace left join pg_attribute a on a.attrelid = c.oid and a.attnum > 0
                where c.relkind in ('r', 'p') and c.relpersistence <> 't' and n.nspname not in ('pg_catalog', 'information_schema')
                    and (n.nspname, c.relname) <> ('blade_clock', 'ahead')
                order by c.oid, a.attnum""")) {
            while (rows.next()) {
                var table = tables.get(rows.getLong(1));
                if (table == null) {
                    table = new Table(shown(rows.getString(2)), shown(rows.getString(3)), rows.getString(4), rows.getLong(5), rows.getLong(6), rows.getBoolean(7),
                            new TreeMap<>());
                    tables.put(rows.getLong(1), table);
                }
                if (rows.getString(9) != null) {
                    table.columns.put(rows.getInt(8), new Column(rows.getString(9), rows.getString(10), rows.getString(11), rows.getString(12),
                            rows.getBoolean(13), rows.getBoolean(14)));
                }
            }
        }
        return tables;
    }

    /** How many columns each table has now, with those that were dropped. */
    public Map<Long, Integer> columns() throws SQLException {
        var columns = new HashMap<Long, Integer>();
        tables().forEach((id, table) -> columns.put(id, table.columns.size()));
        return columns;
    }

    /** A column added since then that every insert must give a value, and those of the running version do not know it. */
    public Optional<String> newColumnWithoutDefault(Map<Long, Integer> before) throws SQLException {
        return tables().entrySet().stream().filter(entry -> before.containsKey(entry.getKey()))
                .flatMap(entry -> entry.getValue().columns.entrySet().stream()
                        .filter(column -> column.getKey() > before.get(entry.getKey()) && column.getValue().needsValue && !column.getValue().dropped)
                        .map(column -> entry.getValue().name + "." + column.getValue().name))
                .findFirst();
    }
}
