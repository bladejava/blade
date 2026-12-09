package dev.bladejava.internal.data;

import dev.bladejava.Blade;
import dev.bladejava.Db;
import dev.bladejava.internal.model.Call;
import dev.bladejava.internal.model.JsonCodec;
import dev.bladejava.internal.model.Library;
import dev.bladejava.internal.model.Types;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.IntPredicate;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * One statement in the program: the method of Db it is given to, the number of its values and the columns it must return, if it returns rows.
 * Kept in the database while the program runs, so that a newer version can see what it would break.
 */
public record Query(String word, String sql, int values, Optional<Map<String, Set<String>>> columns) {
    /** Texts, comments and quoted names. They are matched so that nothing inside them looks like SQL. */
    private static final Pattern QUOTED = Pattern.compile("'(?:[^']|'')*+'|--[^\\n]*+|(?s:/\\*.*?\\*/)|\"[^\"]*+\"|(?s:\\$(\\w*)\\$.*?\\$\\1\\$)");
    private static final Pattern SECOND = Pattern.compile(";\\s*[^;\\s]");
    private static final Pattern KNOWN = Pattern.compile("(?i)^[\\s(]*(select|insert|update|delete|merge|with|values)\\b");
    private static final Pattern OWN_TABLE = Pattern.compile("(?i)\\bblade_\\w");
    private static final Pattern SQL_CLOCK = Pattern.compile("(?i)\\b(current_timestamp|localtimestamp|clock_timestamp|statement_timestamp)\\b");

    /** A template expanded with concrete values for one execution. */
    public record Bound(String sql, Object[] values) {}

    /** A SQL string split into fixed text and optional {@code {...}} parts, skipping quotes, comments and dollar quotes. */
    public record Template(String raw, List<Segment> segments, int optionalCount, int expectedArgs, Optional<String> error) {
        public record Segment(String text, boolean optional, int placeholders) {
            public int consumedArgs() {
                return optional ? Math.max(1, placeholders) : placeholders;
            }
        }

        public record Rendered(String sql, int placeholders) {}

        public static Template parse(String sql) {
            var segments = new ArrayList<Segment>();
            var current = new StringBuilder();
            int placeholders = 0;
            int optionals = 0;
            boolean inOptional = false;
            int length = sql.length();
            for (int i = 0; i < length; ) {
                char c = sql.charAt(i);
                // Escape string literal: E'...' or e'...'
                if ((c == 'E' || c == 'e') && i + 1 < length && sql.charAt(i + 1) == '\''
                        && (i == 0 || !isIdentChar(sql.charAt(i - 1)))) {
                    int end = scanQuoted(sql, i + 1, true);
                    current.append(sql, i, end);
                    i = end;
                } else if (c == '\'') {
                    int end = scanQuoted(sql, i, false);
                    current.append(sql, i, end);
                    i = end;
                } else if (c == '"') {
                    int end = scanDoubleQuoted(sql, i);
                    current.append(sql, i, end);
                    i = end;
                } else if (c == '-' && i + 1 < length && sql.charAt(i + 1) == '-') {
                    int end = sql.indexOf('\n', i + 2);
                    end = end < 0 ? length : end + 1;
                    current.append(sql, i, end);
                    i = end;
                } else if (c == '/' && i + 1 < length && sql.charAt(i + 1) == '*') {
                    int end = scanBlockComment(sql, i);
                    current.append(sql, i, end);
                    i = end;
                } else if (c == '$') {
                    int tagEnd = dollarTagEnd(sql, i);
                    if (tagEnd > 0) {
                        var tag = sql.substring(i, tagEnd);
                        int close = sql.indexOf(tag, tagEnd);
                        int end = close < 0 ? length : close + tag.length();
                        current.append(sql, i, end);
                        i = end;
                    } else {
                        current.append(c);
                        i++;
                    }
                } else if (c == '?') {
                    if (i + 1 < length && sql.charAt(i + 1) == '?') {
                        current.append("??");
                        i += 2;
                    } else {
                        current.append('?');
                        placeholders++;
                        i++;
                    }
                } else if (c == '{') {
                    if (inOptional) {
                        return new Template(sql, List.of(), 0, 0, Optional.of("Optional SQL parts {...} cannot be nested"));
                    }
                    if (!current.isEmpty() || placeholders > 0) {
                        segments.add(new Segment(current.toString(), false, placeholders));
                        current.setLength(0);
                        placeholders = 0;
                    }
                    inOptional = true;
                    i++;
                } else if (c == '}') {
                    if (!inOptional) {
                        return new Template(sql, List.of(), 0, 0, Optional.of("Unexpected '}' in SQL"));
                    }
                    var part = current.toString();
                    if (part.isBlank()) {
                        return new Template(sql, List.of(), 0, 0, Optional.of("Optional SQL part '{}' is empty"));
                    }
                    segments.add(new Segment(part, true, placeholders));
                    current.setLength(0);
                    placeholders = 0;
                    optionals++;
                    inOptional = false;
                    i++;
                } else {
                    current.append(c);
                    i++;
                }
            }
            if (inOptional) {
                return new Template(sql, List.of(), 0, 0, Optional.of("Unclosed '{' in SQL"));
            }
            if (!current.isEmpty() || placeholders > 0) {
                segments.add(new Segment(current.toString(), false, placeholders));
            }
            int expected = segments.stream().mapToInt(Segment::consumedArgs).sum();
            return new Template(sql, List.copyOf(segments), optionals, expected, Optional.empty());
        }

        private static boolean isIdentChar(char c) {
            return Character.isLetterOrDigit(c) || c == '_' || c == '$';
        }

        private static int scanQuoted(String sql, int start, boolean escape) {
            int length = sql.length();
            for (int i = start + 1; i < length; i++) {
                char c = sql.charAt(i);
                if (escape && c == '\\' && i + 1 < length) {
                    i++;
                } else if (c == '\'') {
                    if (i + 1 < length && sql.charAt(i + 1) == '\'') i++;
                    else return i + 1;
                }
            }
            return length;
        }

        private static int scanDoubleQuoted(String sql, int start) {
            int length = sql.length();
            for (int i = start + 1; i < length; i++) {
                if (sql.charAt(i) == '"') {
                    if (i + 1 < length && sql.charAt(i + 1) == '"') i++;
                    else return i + 1;
                }
            }
            return length;
        }

        private static int scanBlockComment(String sql, int start) {
            int length = sql.length();
            int depth = 1;
            for (int i = start + 2; i < length; i++) {
                char c = sql.charAt(i);
                if (c == '/' && i + 1 < length && sql.charAt(i + 1) == '*') {
                    depth++;
                    i++;
                } else if (c == '*' && i + 1 < length && sql.charAt(i + 1) == '/') {
                    depth--;
                    i++;
                    if (depth == 0) return i + 1;
                }
            }
            return length;
        }

        /** End index (exclusive) of a Postgres dollar-quote tag $tag$, or -1 if not one. */
        private static int dollarTagEnd(String sql, int start) {
            int length = sql.length();
            if (start + 1 < length && sql.charAt(start + 1) == '$') return start + 2;
            if (start + 1 >= length) return -1;
            char first = sql.charAt(start + 1);
            if (!Character.isLetter(first) && first != '_') return -1;
            for (int i = start + 2; i < length; i++) {
                char c = sql.charAt(i);
                if (c == '$') return i + 1;
                if (!Character.isLetterOrDigit(c) && c != '_') return -1;
            }
            return -1;
        }

        public Rendered render(IntPredicate keepOptional) {
            var out = new StringBuilder(raw.length());
            int placeholders = 0;
            int index = 0;
            for (var segment : segments) {
                if (!segment.optional) {
                    out.append(segment.text);
                    placeholders += segment.placeholders;
                } else if (keepOptional.test(index++)) {
                    out.append(segment.text);
                    placeholders += segment.placeholders;
                } else {
                    out.append(' ');
                }
            }
            return new Rendered(out.toString(), placeholders);
        }

        public Bound bind(Object[] values) {
            if (optionalCount == 0) return new Bound(raw, values);
            if (values.length != expectedArgs) {
                throw new IllegalStateException("This SQL expects " + expectedArgs + " values, not " + values.length + ": " + raw);
            }
            var out = new StringBuilder(raw.length());
            var bound = new ArrayList<>(values.length);
            int pos = 0;
            for (var segment : segments) {
                if (!segment.optional) {
                    out.append(segment.text);
                    for (int i = 0; i < segment.placeholders; i++) bound.add(values[pos++]);
                } else if (segment.placeholders == 0) {
                    var flag = values[pos++];
                    if (!(flag instanceof Boolean include)) {
                        throw new IllegalStateException("Optional SQL part '{" + segment.text + "}' has no ? and takes a boolean, not "
                                + (flag == null ? "null" : flag.getClass().getSimpleName()));
                    }
                    out.append(include ? segment.text : " ");
                } else {
                    int empty = 0;
                    for (int i = 0; i < segment.placeholders; i++) {
                        var value = values[pos + i];
                        if (value == null || value instanceof Optional<?> opt && opt.isEmpty()) empty++;
                    }
                    if (empty == segment.placeholders) {
                        out.append(' ');
                        pos += segment.placeholders;
                    } else if (empty == 0) {
                        out.append(segment.text);
                        for (int i = 0; i < segment.placeholders; i++) {
                            var value = values[pos++];
                            bound.add(value instanceof Optional<?> opt ? opt.get() : value);
                        }
                    } else {
                        throw new IllegalStateException("Optional SQL part '{" + segment.text
                                + "}' has both empty and present values. Pass all values or leave all empty.");
                    }
                }
            }
            return new Bound(out.toString(), bound.toArray());
        }
    }

    /** What is wrong with the text alone. */
    public Optional<String> refusal(Library.Place place) {
        var plain = withoutTexts(sql);
        if (SECOND.matcher(plain).find()) return Optional.of("One call runs one statement, and this SQL has more. Call Db once for each");
        if (OWN_TABLE.matcher(plain).find()) return Optional.of("Names that start with blade_ are for Blade's own tables");
        if (!KNOWN.matcher(plain).find()) {
            return Optional.of("Db runs select, insert, update, delete, merge and with. Blade runs the transactions, and tables are changed by a file in db/");
        }
        if (place == Library.Place.TRANSACTION && SQL_CLOCK.matcher(plain).find()) {
            return Optional.of("The clock is Blade's, so a test can move it. Use now() instead of current_timestamp, localtimestamp, clock_timestamp() or statement_timestamp()");
        }
        var template = Template.parse(sql);
        if (template.error().isPresent()) return template.error();
        return word.equals("page") || word.equals("after") ? Paged.refusal(sql, word.equals("after")) : Optional.empty();
    }

    /** Blade's users are the one table of its own that others may refer to. */
    public static boolean touchesOwnTables(String change) {
        return OWN_TABLE.matcher(withoutTexts(change).replaceAll("(?i)\\breferences\\s+blade_user\\b", "")).find();
    }

    /** Texts and comments become spaces, as many as they had characters; quoted names stay. */
    public static String blanked(String sql) {
        return QUOTED.matcher(sql).replaceAll(match -> match.group().charAt(0) == '"' ? "$0" : " ".repeat(match.group().length()));
    }

    /** Texts and comments become a space; quoted names stay. */
    public static String withoutTexts(String sql) {
        return QUOTED.matcher(sql).replaceAll(match -> match.group().charAt(0) == '"' ? "$0" : " ");
    }

    /** What is wrong with it for these tables. Postgres reads the statement and does not run it. */
    public Optional<String> mistake(Connection connection) throws SQLException {
        var template = Template.parse(sql);
        if (template.error().isPresent()) return template.error();
        if (template.optionalCount() == 0) return mistake(connection, sql, values);
        if (values != template.expectedArgs()) {
            return Optional.of("This SQL expects " + template.expectedArgs() + " values (each ? and each {...} without ?) but gets " + values);
        }
        // Prepare with all optional parts left out, with each one kept alone, and with all kept.
        var variants = new ArrayList<Template.Rendered>();
        variants.add(template.render(_ -> false));
        for (int i = 0; i < template.optionalCount(); i++) {
            int kept = i;
            variants.add(template.render(index -> index == kept));
        }
        if (template.optionalCount() >= 2) variants.add(template.render(_ -> true));
        for (var variant : variants) {
            var mistake = mistake(connection, variant.sql(), variant.placeholders());
            if (mistake.isPresent()) return mistake;
        }
        return Optional.empty();
    }

    private Optional<String> mistake(Connection connection, String statementSql, int expectedValues) throws SQLException {
        var savepoint = connection.setSavepoint();
        try (var statement = connection.prepareStatement(statementSql)) {
            int expected = statement.getParameterMetaData().getParameterCount();
            if (expected != expectedValues) return Optional.of("This SQL has " + expected + " ? but gets " + expectedValues + " values");
            var result = statement.getMetaData();
            if (columns.isEmpty()) return result == null ? Optional.empty() : Optional.of("This SQL returns rows. Use Db.list or Db.one");
            if (result == null) return Optional.of("This SQL returns no rows. Use Db.run, or add `returning *`");
            var found = new LinkedHashMap<String, String>();
            for (int i = 1; i <= result.getColumnCount(); i++) {
                var name = columns.get().containsKey("") ? "" : Types.camelCase(result.getColumnLabel(i));
                if (found.put(name, postgres(result.getColumnTypeName(i))) != null) {
                    return Optional.of(name.isEmpty() ? "A single value is read from one column, and this SQL returns " + result.getColumnCount()
                            : "This SQL returns '" + result.getColumnLabel(i) + "' twice");
                }
            }
            var mismatch = mismatch(found);
            if (mismatch.isPresent() || !(word.equals("page") || word.equals("after"))) return mismatch;
            return Paged.mistake(connection, statementSql, expectedValues, result, word.equals("after") ? Optional.of(columns.get().keySet()) : Optional.empty());
        } catch (SQLException e) {
            return Optional.of(e.getMessage().replaceFirst("^ERROR: ", "").replaceAll("\\s*\\n\\s*", ". "));
        } finally {
            connection.rollback(savepoint);
        }
    }

    /** The driver has names of its own for columns that count by themselves. */
    private static String postgres(String type) {
        return switch (type) {
            case "bigserial" -> "int8";
            case "serial" -> "int4";
            case "smallserial" -> "int2";
            default -> type;
        };
    }

    private Optional<String> mismatch(Map<String, String> found) {
        for (var column : columns.get().entrySet()) {
            var type = found.get(column.getKey());
            if (type == null) return Optional.of("The record has '" + column.getKey() + "', but the SQL returns " + found.keySet());
            if (!Types.fits(column.getValue(), type)) {
                return Optional.of("The column" + (column.getKey().isEmpty() ? "" : " for '" + column.getKey() + "'") + " is " + type + ", and the Java type reads "
                        + (column.getValue().isEmpty() ? "text" : String.join(", ", new TreeSet<>(column.getValue()))));
            }
        }
        return Optional.empty();
    }

    /** A column that nobody reads is a mistake in new code, and normal for a version that is older than its tables. */
    public Optional<String> extraColumns(Connection connection) throws SQLException {
        if (columns.isEmpty() || columns.get().containsKey("")) return Optional.empty();
        var template = Template.parse(sql);
        if (template.optionalCount() == 0) return extraColumns(connection, sql);
        var first = extraColumns(connection, template.render(_ -> false).sql());
        return first.isPresent() ? first : extraColumns(connection, template.render(_ -> true).sql());
    }

    private Optional<String> extraColumns(Connection connection, String statementSql) throws SQLException {
        try (var statement = connection.prepareStatement(statementSql)) {
            var result = statement.getMetaData();
            for (int i = 1; i <= result.getColumnCount(); i++) {
                if (!columns.get().containsKey(Types.camelCase(result.getColumnLabel(i)))) {
                    return Optional.of("The SQL returns '" + result.getColumnLabel(i) + "', but the record has " + columns.get().keySet());
                }
            }
            return Optional.empty();
        }
    }

    // ---- For the database

    public static String print(List<Query> queries) {
        return JsonCodec.print(queries.stream().map(query -> {
            var json = JsonCodec.object("word", query.word, "sql", query.sql, "values", query.values);
            query.columns.ifPresent(columns -> json.put("columns", columns.entrySet().stream()
                    .collect(Collectors.toMap(Map.Entry::getKey, column -> List.copyOf(column.getValue())))));
            return json;
        }).toList());
    }

    public static List<Query> parse(String text) {
        return ((List<?>) JsonCodec.parse(text)).stream().map(item -> {
            var json = (Map<?, ?>) item;
            var columns = Optional.ofNullable((Map<?, ?>) json.get("columns")).map(map -> map.entrySet().stream()
                    .collect(Collectors.toMap(column -> (String) column.getKey(),
                            column -> ((List<?>) column.getValue()).stream().map(String.class::cast).collect(Collectors.toSet()))));
            return new Query((String) Objects.requireNonNullElse(json.get("word"), "list"), (String) json.get("sql"), ((Number) json.get("values")).intValue(), columns.map(Map::copyOf));
        }).toList();
    }
}
