package dev.bladejava.internal.model;

import dev.bladejava.Problem;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Internal JSON tree parser and printer with the contract's depth, duplicate-key, digit-length, and exponent limits.
 */
public final class JsonCodec {
    public static final int MAX_DEPTH = 64;
    private static final BigDecimal MAX_EXPONENT = new BigDecimal(1000);
    private static final int MAX_NUMBER_LENGTH = 1100;
    private static final Pattern NUMBER = Pattern.compile("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?");

    private JsonCodec() {}

    /** An object from name, value, name, value, in that order. */
    public static Map<String, Object> object(Object... pairs) {
        var map = new LinkedHashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) map.put((String) pairs[i], pairs[i + 1]);
        return map;
    }

    public static Object parse(String text) {
        return new Parser(text).whole();
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> parseObject(String text) {
        if (parse(text) instanceof Map<?, ?> map) return (Map<String, Object>) map;
        throw new Problem("Send a JSON object, for example {}");
    }

    public static BigDecimal number(String text) {
        if (text.length() > MAX_NUMBER_LENGTH) throw new Problem("a number has too many digits");
        if (!NUMBER.matcher(text).matches()) throw new Problem("'" + text + "' is not a number");
        checkExponent(text);
        var number = new BigDecimal(text);
        checkExponent(number.toString());
        return number;
    }

    private static void checkExponent(String number) {
        int e = Math.max(number.indexOf('e'), number.indexOf('E'));
        if (e > 0 && new BigDecimal(number.substring(e + 1)).abs().compareTo(MAX_EXPONENT) > 0) {
            throw new Problem("a number has an exponent beyond ±" + MAX_EXPONENT);
        }
    }

    private static final class Parser {
        private final String text;
        private int at;

        Parser(String text) {
            this.text = text;
        }

        Object whole() {
            var value = value(0);
            peek();
            if (at < text.length()) throw bad("extra text after the end");
            return value;
        }

        private Object value(int depth) {
            char c = peek();
            return switch (c) {
                case '{' -> parseObject(depth + 1);
                case '[' -> parseArray(depth + 1);
                case '"' -> parseString();
                case 't' -> word("true", true);
                case 'f' -> word("false", false);
                case 'n' -> word("null", null);
                default -> {
                    int start = at;
                    while (at < text.length() && "+-.eE0123456789".indexOf(text.charAt(at)) >= 0) at++;
                    if (at == start) throw bad("a value is expected");
                    try {
                        yield number(text.substring(start, at));
                    } catch (Problem p) {
                        throw bad(p.getMessage());
                    }
                }
            };
        }

        private Map<String, Object> parseObject(int depth) {
            open(depth);
            var map = new LinkedHashMap<String, Object>();
            if (skip('}')) return map;
            do {
                if (peek() != '"') throw bad("a name in double quotes is expected");
                var key = parseString();
                if (!skip(':')) throw bad("':' is expected");
                if (map.containsKey(key)) throw bad("'" + key + "' appears twice");
                map.put(key, value(depth));
            } while (skip(','));
            if (!skip('}')) throw bad("',' or '}' is expected");
            return map;
        }

        private List<Object> parseArray(int depth) {
            open(depth);
            var list = new ArrayList<>();
            if (skip(']')) return list;
            do list.add(value(depth)); while (skip(','));
            if (!skip(']')) throw bad("',' or ']' is expected");
            return list;
        }

        private void open(int depth) {
            if (depth > MAX_DEPTH) throw bad("it is nested more than " + MAX_DEPTH + " levels deep");
            at++;
        }

        private String parseString() {
            var out = new StringBuilder();
            for (at++; at < text.length(); at++) {
                char c = text.charAt(at);
                if (c == '"') {
                    at++;
                    return out.toString();
                }
                if (c < ' ') throw bad("a control character inside text must be escaped");
                out.append(c == '\\' ? escaped() : c);
            }
            throw bad("text is not closed");
        }

        private char escaped() {
            char c = ++at < text.length() ? text.charAt(at) : 0;
            return switch (c) {
                case '"', '\\', '/' -> c;
                case 'b' -> '\b';
                case 'f' -> '\f';
                case 'n' -> '\n';
                case 'r' -> '\r';
                case 't' -> '\t';
                case 'u' -> {
                    int code = 0;
                    for (int i = 0; i < 4; i++) {
                        int digit = ++at < text.length() && text.charAt(at) < 128 ? Character.digit(text.charAt(at), 16) : -1;
                        if (digit < 0) throw bad("\\u needs four hex digits");
                        code = code * 16 + digit;
                    }
                    yield (char) code;
                }
                default -> throw bad("unknown escape");
            };
        }

        private Object word(String word, Object value) {
            if (!text.startsWith(word, at)) throw bad("a value is expected");
            at += word.length();
            return value;
        }

        private boolean skip(char c) {
            if (peek() != c) return false;
            at++;
            return true;
        }

        private char peek() {
            while (at < text.length() && " \t\r\n".indexOf(text.charAt(at)) >= 0) at++;
            return at < text.length() ? text.charAt(at) : 0;
        }

        private Problem bad(String why) {
            return new Problem("Invalid JSON at character " + (at + 1) + ": " + why);
        }
    }

    public static String print(Object tree) {
        var out = new StringBuilder();
        print(tree, 0, out);
        return out.toString();
    }

    public static void print(Object tree, int depth, StringBuilder out) {
        if (depth >= MAX_DEPTH && (tree instanceof Map || tree instanceof List)) {
            throw new IllegalStateException("A value is nested more than " + MAX_DEPTH + " levels deep");
        }
        switch (tree) {
            case Map<?, ?> map -> {
                var comma = "{";
                for (var entry : map.entrySet()) {
                    out.append(comma);
                    print((String) entry.getKey(), out);
                    out.append(':');
                    print(entry.getValue(), depth + 1, out);
                    comma = ",";
                }
                out.append(map.isEmpty() ? "{}" : "}");
            }
            case List<?> list -> {
                var comma = "[";
                for (var item : list) {
                    out.append(comma);
                    print(item, depth + 1, out);
                    comma = ",";
                }
                out.append(list.isEmpty() ? "[]" : "]");
            }
            case String s -> print(s, out);
            case BigDecimal n -> {
                try {
                    number(n.toString());
                } catch (Problem p) {
                    throw new IllegalStateException("Cannot write a number as JSON: " + p.getMessage());
                }
                out.append(n);
            }
            case null, default -> out.append(tree);
        }
    }

    private static void print(String s, StringBuilder out) {
        out.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"' || c == '\\') {
                out.append('\\').append(c);
            } else if (c == '\n') {
                out.append("\\n");
            } else if (Character.isHighSurrogate(c) && i + 1 < s.length() && Character.isLowSurrogate(s.charAt(i + 1))) {
                out.append(c).append(s.charAt(++i));
            } else if (c < ' ' || Character.isSurrogate(c)) {
                out.append(String.format("\\u%04x", (int) c));
            } else {
                out.append(c);
            }
        }
        out.append('"');
    }
}
