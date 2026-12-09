package dev.bladejava.internal.data;

import dev.bladejava.internal.model.Bridge;

import dev.bladejava.Blade;
import dev.bladejava.Db;
import dev.bladejava.Page;
import dev.bladejava.Paging;
import dev.bladejava.Problem;
import dev.bladejava.Read;
import dev.bladejava.Slice;
import dev.bladejava.internal.model.JsonCodec;
import dev.bladejava.internal.model.Types;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.postgresql.PGResultSetMetaData;

/**
 * What {@link Db#page} and {@link Db#after} make of the program's SQL. Blade only writes around the constant text,
 * so a page number or a cursor is never more than a value bound to a {@code ?}.
 */
public final class Paged {
    private static final Pattern ORDER_BY = Pattern.compile("(?i)\\border\\s+by\\b");
    private static final Pattern LIMIT = Pattern.compile("(?i)\\blimit\\b|\\boffset\\b|\\bfetch\\s+(first|next)\\b");
    private static final Pattern WINDOW = Pattern.compile("(?i)\\bover\\s*\\(|\\bover\\s+\\w|\\bwindow\\s+\\w+\\s+as\\b");
    private static final Pattern SORT = Pattern.compile("(?i)\\s*(?:(?:\\w+|\"[^\"]+\")\\.)?(\\w+|\"[^\"]+\")(?:\\s+(asc|desc))?\\s*");
    private static final Pattern VALUE = Pattern.compile("(?<!\\?)\\?(?!\\?)");
    private static final String PAGE = "\nlimit ? offset ?";

    /** The statement without its own order by; the order by; and how many of the values are in it, which are the last ones. */
    private record Split(String body, String orderBy, int orderValues) {}

    /** The columns Db.after sorts by, as the SQL writes them and as the result names them, and whether from large to small. */
    private record Sort(List<String> written, List<String> labels, boolean descending) {}

    private Paged() {}

    // ---- At startup

    /** What is wrong with the text alone. */
    public static Optional<String> refusal(String sql, boolean after) {
        var plain = Query.blanked(sql);
        if (!topLevel(plain, LIMIT).isEmpty()) return Optional.of("Blade adds limit and offset itself. Remove them from the SQL");
        if (topLevel(plain, ORDER_BY).isEmpty()) {
            return Optional.of("A page needs an order by, or pages would overlap. End the SQL with one, such as order by id desc");
        }
        if (!after) return Optional.empty();
        if (WINDOW.matcher(plain).find()) {
            return Optional.of("Db.after cannot see through a window function, so each page would read every row. Use Db.page");
        }
        try {
            sort(sql);
            return Optional.empty();
        } catch (IllegalStateException e) {
            return Optional.of(e.getMessage());
        }
    }

    /**
     * What is wrong with the statements made of this one, which Postgres reads and does not run. Result is that of sql.
     * Read is what the type of Db.after reads: the names of its fields, or "" for a single value.
     */
    public static Optional<String> mistake(Connection connection, String sql, int values, ResultSetMetaData result, Optional<Set<String>> read) throws SQLException {
        if (read.isEmpty()) {
            var split = split(sql);
            return prepare(connection, "Db.page reads a page with", sql + PAGE, values + 2)
                    .or(() -> prepare(connection, "Db.page counts the rows with", count(split), values - split.orderValues()));
        }
        var sort = sort(sql);
        var labels = new ArrayList<String>();
        for (int i = 1; i <= result.getColumnCount(); i++) labels.add(result.getColumnLabel(i));
        for (var label : sort.labels()) {
            int column = labels.indexOf(label) + 1;
            if (column == 0) return Optional.of("Db.after sorts by columns the SQL returns, by the names it returns them with, and '" + label + "' is none of " + labels);
            if (!read.get().contains("") && !read.get().contains(Types.camelCase(label))) {
                return Optional.of("Db.after writes the next cursor from '" + label + "' of the last row, so the record needs the field " + Types.camelCase(label));
            }
            if (result.isNullable(column) != ResultSetMetaData.columnNoNulls) {
                return Optional.of("Db.after sorts by '" + label + "', which may be null, and a null cannot say where the next page starts. "
                        + "Sort by columns of a table that are not null");
            }
        }
        var last = sort.labels().getLast();
        if (!unique(connection, result.unwrap(PGResultSetMetaData.class), labels.indexOf(last) + 1)) {
            return Optional.of("Db.after sorts by '" + last + "' last, which is not a column with a unique index, so two rows could tie "
                    + "where a page ends. End the order by with such a column, such as the id of the table the rows come from");
        }
        var split = split(sql);
        return prepare(connection, "Db.after reads the first rows with", after(split, sort, true), values + 1)
                .or(() -> prepare(connection, "Db.after reads the rows after a cursor with", after(split, sort, false), values + sort.labels().size() + 1));
    }

    private static Optional<String> prepare(Connection connection, String what, String sql, int values) {
        try (var statement = connection.prepareStatement(sql)) {
            int expected = statement.getParameterMetaData().getParameterCount();
            if (expected != values) return Optional.of(what + " " + expected + " ? and gets " + values + " values: " + sql);
            statement.getMetaData();
            return Optional.empty();
        } catch (SQLException e) {
            return Optional.of(what + ": " + sql + "\n    and Postgres says: " + e.getMessage().replaceFirst("^ERROR: ", "").replaceAll("\\s*\\n\\s*", ". "));
        }
    }

    /** A unique index of this one column. It does not prove that a join keeps it unique, so a page that ends in a tie fails. */
    private static boolean unique(Connection connection, PGResultSetMetaData result, int column) throws SQLException {
        var table = result.getBaseTableName(column);
        if (table.isEmpty()) return false;
        try (var statement = connection.prepareStatement("""
                select exists(select from pg_index i join pg_attribute a on a.attrelid = i.indrelid and a.attnum = i.indkey[0]
                where i.indrelid = to_regclass(format('%I.%I', ?::text, ?::text)) and i.indisunique and i.indnkeyatts = 1 and i.indpred is null and a.attname = ?)""")) {
            statement.setString(1, result.getBaseSchemaName(column));
            statement.setString(2, table);
            statement.setString(3, result.getBaseColumnName(column));
            try (var rows = statement.executeQuery()) {
                return rows.next() && rows.getBoolean(1);
            }
        }
    }

    // ---- At a call

    public static <T> Page<T> page(Class<T> type, Paging paging, Query.Bound bound) {
        if (Bridge.pagingAfter(paging).isPresent()) throw new IllegalStateException("Db.page counts pages, and this Paging has a cursor of Db.after. Use Db.after");
        var split = split(bound.sql());
        var items = Sql.list(type, bound.sql() + PAGE, with(bound.values(), Bridge.pagingSize(paging), (long) (Bridge.pagingPage(paging) - 1) * Bridge.pagingSize(paging)));
        long total = Sql.list(Long.class, count(split), Arrays.copyOf(bound.values(), bound.values().length - split.orderValues())).getFirst();
        return new Page<>(items, total, Bridge.pagingPage(paging), Bridge.pagingSize(paging));
    }

    public static <T> Slice<T> after(Class<T> type, Paging paging, Query.Bound bound) {
        if (Bridge.pagingPage(paging) != 1) throw new IllegalStateException("Db.after goes on from a cursor, and this Paging asks for page " + Bridge.pagingPage(paging) + ". Use Db.page");
        var split = split(bound.sql());
        var sort = sort(bound.sql());
        var cursor = Bridge.pagingAfter(paging).map(next -> read(type, sort, next));
        var values = cursor.map(given -> with(bound.values(), given.toArray())).orElse(bound.values());
        var rows = Sql.list(type, after(split, sort, cursor.isEmpty()), with(values, Bridge.pagingSize(paging) + 1));
        if (rows.size() <= Bridge.pagingSize(paging)) return new Slice<>(rows, Optional.empty());
        var last = key(type, sort, rows.get(Bridge.pagingSize(paging) - 1));
        if (last.equals(key(type, sort, rows.get(Bridge.pagingSize(paging))))) {
            throw new IllegalStateException("Db.after found two rows with the same " + sort.labels() + " where a page ends, so the next page would "
                    + "lose one. Sort by columns that are unique in the result, such as the id of the table each row comes from: " + bound.sql());
        }
        var next = Base64.getUrlEncoder().withoutPadding().encodeToString(JsonCodec.print(last).getBytes(StandardCharsets.UTF_8));
        return new Slice<>(List.copyOf(rows.subList(0, Bridge.pagingSize(paging))), Optional.of(next));
    }

    /** The sort values of a row, as JSON. */
    private static List<Object> key(Class<?> type, Sort sort, Object row) {
        return sort.labels().stream().map(label -> {
            var value = Types.toJson(Types.columnKind(type, label), Types.columnValue(type, row, label));
            if (value == null) throw new IllegalStateException("Db.after sorts by '" + label + "', and a row has none");
            return value;
        }).toList();
    }

    /** The values of a cursor that a caller sent, each checked as the column it stands for. */
    private static List<Object> read(Class<?> type, Sort sort, String next) {
        Object json;
        try {
            json = JsonCodec.parse(new String(Base64.getUrlDecoder().decode(next), StandardCharsets.UTF_8));
        } catch (RuntimeException e) {
            json = null;
        }
        if (!(json instanceof List<?> values) || values.size() != sort.labels().size()) {
            throw Problem.at("after", "This is not a cursor of this list. Leave after out for the first rows, then send the next of the answer before");
        }
        var read = new ArrayList<>();
        for (int i = 0; i < values.size(); i++) read.add(Types.fromCaller(Types.columnKind(type, sort.labels().get(i)), values.get(i), "after"));
        return read;
    }

    // ---- The statements

    private static Split split(String sql) {
        var plain = Query.blanked(sql);
        var order = topLevel(plain, ORDER_BY).getLast();
        return new Split(sql.substring(0, order.start()), sql.substring(order.end()),
                (int) VALUE.matcher(plain.substring(order.end())).results().count());
    }

    private static Sort sort(String sql) {
        var plain = Query.blanked(sql);
        var orderBy = topLevel(plain, ORDER_BY).getLast();
        var written = new ArrayList<String>();
        var labels = new ArrayList<String>();
        var directions = new ArrayList<Boolean>();
        int depth = 0;
        int start = orderBy.end();
        for (int i = start; i <= plain.length(); i++) {
            char c = i < plain.length() ? plain.charAt(i) : ',';
            if (c == '(') depth++;
            if (c == ')') depth--;
            if (c != ',' || depth > 0) continue;
            var item = sql.substring(start, i);
            var matcher = SORT.matcher(item);
            if (!matcher.matches()) {
                throw new IllegalStateException("Db.after sorts by columns the SQL returns, such as order by created_at desc, id desc, and not by '" + item.strip() + "'");
            }
            var name = matcher.group(1);
            written.add(name);
            labels.add(name.startsWith("\"") ? name.substring(1, name.length() - 1) : name.toLowerCase(Locale.ROOT));
            directions.add("desc".equalsIgnoreCase(matcher.group(2)));
            start = i + 1;
        }
        if (directions.stream().distinct().count() > 1) {
            throw new IllegalStateException("Db.after sorts all columns the same way, all asc or all desc, so that one comparison finds where the next page starts");
        }
        return new Sort(List.copyOf(written), List.copyOf(labels), directions.getFirst());
    }

    private static String count(Split split) {
        return "select count(*) from (\n" + split.body() + "\n) q";
    }

    /** What Db.after runs for this SQL: for the first rows, or for those after a cursor. */
    public static String afterStatement(String sql, boolean first) {
        return after(split(sql), sort(sql), first);
    }

    /** The order by is outside: inside, Postgres would sort every row before it looks at the cursor. */
    private static String after(Split split, Sort sort, boolean first) {
        var direction = sort.descending() ? " desc" : "";
        var where = first ? "" : " where (" + String.join(", ", sort.written()) + ") " + (sort.descending() ? "<" : ">")
                + " (" + sort.written().stream().map(_ -> "?").collect(Collectors.joining(", ")) + ")";
        return "select * from (\n" + split.body() + "\n) q" + where + " order by "
                + sort.written().stream().map(column -> column + direction).collect(Collectors.joining(", ")) + " limit ?";
    }

    /** Where a pattern matches outside of parentheses. */
    private static List<MatchResult> topLevel(String plain, Pattern pattern) {
        var found = new ArrayList<MatchResult>();
        var matcher = pattern.matcher(plain);
        int depth = 0;
        int at = 0;
        while (matcher.find()) {
            for (; at < matcher.start(); at++) depth += plain.charAt(at) == '(' ? 1 : plain.charAt(at) == ')' ? -1 : 0;
            if (depth == 0) found.add(matcher.toMatchResult());
        }
        return found;
    }

    private static Object[] with(Object[] values, Object... more) {
        var all = Arrays.copyOf(values, values.length + more.length);
        System.arraycopy(more, 0, all, values.length, more.length);
        return all;
    }
}
