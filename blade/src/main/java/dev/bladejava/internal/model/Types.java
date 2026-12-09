package dev.bladejava.internal.model;

import dev.bladejava.Blade;
import dev.bladejava.Json;
import dev.bladejava.Page;
import dev.bladejava.Problem;
import dev.bladejava.Response;
import dev.bladejava.Secret;
import dev.bladejava.Slice;
import dev.bladejava.Upload;
import dev.bladejava.User;

import java.lang.invoke.MethodType;
import java.lang.reflect.Array;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.math.BigDecimal;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * The only place that knows which Java types Blade supports.
 * Reflection is read once, at startup, into a {@link Kind}; converting and describing values only looks at that.
 */
public final class Types {
    private static final Map<String, Object> INTEGER = JsonCodec.object("type", "integer");
    private static final Map<String, Object> NUMBER = JsonCodec.object("type", "number");
    private static final Pattern UNDERSCORE = Pattern.compile("_(.)");

    private static final Set<String> WHOLE = Set.of("int2", "int4", "int8", "numeric"); // count(*) is int8, sum of those numeric
    private static final Set<String> JSON_COLUMNS = Set.of("jsonb", "json");
    private static final BigDecimal MAX_LONG = BigDecimal.valueOf(1L << 53);

    /** Everything about each scalar. To support a new one, add it here. */
    private static final List<Scalar<?, ?>> SCALARS = List.of(
            new Scalar<>(String.class, String.class, JsonCodec.object("type", "string"),
                    "text without the character U+0000", Types::parseText, text -> text, Set.of()),
            new Scalar<>(Integer.class, BigDecimal.class, INTEGER,
                    "a whole number from -2147483648 to 2147483647", BigDecimal::intValueExact, BigDecimal::new, WHOLE),
            new Scalar<>(Long.class, BigDecimal.class, INTEGER,
                    "a whole number from -2^53 to 2^53", Types::parseLong, Types::printLong, WHOLE),
            new Scalar<>(Double.class, BigDecimal.class, NUMBER, "a number that fits a double", Types::parseDouble, Types::printDouble,
                    Set.of("float4", "float8", "int2", "int4", "int8", "numeric")),
            new Scalar<>(BigDecimal.class, String.class, JsonCodec.object("type", "string", "format", "decimal"),
                    "a number as text, such as \"12.50\"", JsonCodec::number, Types::printDecimal, WHOLE),
            new Scalar<>(Boolean.class, Boolean.class, JsonCodec.object("type", "boolean"),
                    "true or false", flag -> flag, flag -> flag, Set.of("bool")),
            new Scalar<>(LocalDate.class, String.class, JsonCodec.object("type", "string", "format", "date"),
                    "an existing date such as 2026-07-28", LocalDate::parse, LocalDate::toString, Set.of("date")),
            new Scalar<>(Instant.class, String.class, JsonCodec.object("type", "string", "format", "date-time"),
                    "a time such as 2026-07-28T09:30:00Z", Instant::parse, Instant::toString, Set.of("timestamptz")),
            new Scalar<>(UUID.class, String.class, JsonCodec.object("type", "string", "format", "uuid"),
                    "a UUID such as 123e4567-e89b-12d3-a456-426614174000", Types::parseUuid, UUID::toString, Set.of("uuid")));

    /** The result of a void method, which is always null. */
    public static final Kind NOTHING = new Scalar<>(Void.class, Void.class, Map.of(), "nothing", none -> none, none -> none, Set.of());
    /** The result of a method returning a raw {@link Response}. */
    public static final Kind RESPONSE = new ResponseOf();

    private Types() {}

    // ---- The model

    /** A supported type. */
    public sealed interface Kind permits Scalar, ListOf, MapOf, OptionalOf, RecordOf, AnyJson, ResponseOf, UploadOf {}

    /**
     * A single value, written in JSON as a J: String, BigDecimal or Boolean. Parse throws when the value does not fit.
     * The columns are the Postgres types it can be read from; none means every type that is not here for another scalar.
     */
    public record Scalar<J, T>(Class<T> type, Class<J> json, Map<String, Object> schema, String expected,
                        Function<J, T> parse, Function<T, J> print, Set<String> columns, Class<?> source) implements Kind {
        Scalar(Class<T> type, Class<J> json, Map<String, Object> schema, String expected,
               Function<J, T> parse, Function<T, J> print, Set<String> columns) {
            this(type, json, schema, expected, parse, print, columns, type);
        }
    }

    public record ListOf(Kind item) implements Kind {}

    /** With text as keys. */
    public record MapOf(Kind item) implements Kind {}

    public record OptionalOf(Kind item) implements Kind {}

    /** Any JSON, kept as it is. */
    public record AnyJson() implements Kind {}

    /** A raw HTTP Response, returned only by actions (never in records or parameters). */
    public record ResponseOf() implements Kind {}

    /** An uploaded file stored in blade_file and referenced as a UUID in Postgres and action inputs. */
    public record UploadOf() implements Kind {}

    /** A class rather than a record because a Java record may contain itself, so equality must be identity. */
    public static final class RecordOf implements Kind {
        private final Class<?> type;
        private final Constructor<?> constructor;
        private final List<Method> accessors;
        private final Fields fields;

        /** Item is what the List of a Page or a Slice holds, and null for a record without type parameters. */
        private RecordOf(Class<?> type, String where, Map<Class<?>, RecordOf> known, Kind item) {
            this.type = type;
            if (item == null) known.put(type, this);
            var components = List.of(type.getRecordComponents());
            accessors = components.stream().map(RecordComponent::getAccessor).toList();
            accessors.forEach(accessor -> accessor.setAccessible(true));
            try {
                constructor = type.getDeclaredConstructor(
                        components.stream().map(RecordComponent::getType).toArray(Class<?>[]::new));
                constructor.setAccessible(true);
            } catch (NoSuchMethodException e) {
                throw new AssertionError("Every record has this constructor", e);
            }
            fields = new Fields(type.getSimpleName(), components.stream().map(component -> {
                var inside = where + ", field '" + component.getName() + "' of " + type.getSimpleName();
                var kind = item != null && component.getType() == List.class ? new ListOf(item) : kind(component.getGenericType(), inside, known);
                return new Field(component.getName(), kind, zero(component.getType()));
            }).toList());
        }

        public Class<?> type() {
            return type;
        }

        public Fields fields() {
            return fields;
        }

        /** A Page or a Slice, which differ by what they hold, so each is written where it is used. */
        public boolean generic() {
            return type.getTypeParameters().length > 0;
        }
    }

    /** One record component or method parameter. Zero is the value of an unset primitive, and null for other types. */
    public record Field(String name, Kind kind, Object zero) {}

    /** The components of a record or the parameters of an action: in JSON, both are the fields of an object. */
    public record Fields(String owner, List<Field> list) {
        private List<String> names() {
            return list.stream().map(Field::name).toList();
        }

        /** Values for a method call, from the JSON object a caller sent. */
        public Object[] arguments(Map<String, ?> json) {
            return new ArgumentReader().fields(this, json, "");
        }

        /** The JSON object that stands for these values. */
        public Map<String, Object> toJson(Object[] values) {
            var json = new LinkedHashMap<String, Object>();
            for (int i = 0; i < values.length; i++) json.put(list.get(i).name, Types.toJson(list.get(i).kind, values[i]));
            return json;
        }

        /** The JSON object a query string stands for. A list is its argument repeated, so none at all is an empty list. */
        public Map<String, Object> fromQuery(Map<String, List<String>> query) {
            var json = new LinkedHashMap<String, Object>(query);
            for (var field : list) {
                if (field.kind instanceof ListOf) json.putIfAbsent(field.name, List.of());
                json.computeIfPresent(field.name, (name, texts) ->
                        Types.fromQuery(field.kind, query.getOrDefault(name, List.of()), name));
            }
            return json;
        }

        public Map<String, Object> schema() {
            return Types.schema(this, "#", new HashMap<>());
        }
    }

    // ---- Reflection to model

    /** Such as App.add(String). */
    public static String label(Method method) {
        var types = Arrays.stream(method.getGenericParameterTypes())
                .map(type -> type instanceof Class<?> c ? c.getSimpleName() : type.getTypeName())
                .collect(Collectors.joining(", "));
        return method.getDeclaringClass().getTypeName() + "." + method.getName() + "(" + types + ")";
    }

    public static Fields parameters(String owner, List<Parameter> parameters, String label) {
        return new Fields(owner, parameters.stream()
                .map(parameter -> new Field(parameter.getName(), parameter(parameter, label), null)).toList());
    }

    public static Kind parameter(Parameter parameter, String label) {
        return kind(parameter.getParameterizedType(), "Parameter '" + parameter.getName() + "' of " + label, new HashMap<>());
    }

    /** As class files write it, such as (Ljava/lang/String;J)V. */
    public static String descriptor(Method method) {
        return MethodType.methodType(method.getReturnType(), method.getParameterTypes()).toMethodDescriptorString();
    }

    public static Kind result(Method method, String label) {
        if (method.getReturnType() == void.class) return NOTHING;
        if (method.getReturnType() == Response.class) return RESPONSE;
        return kind(method.getGenericReturnType(), "The result of " + label, new HashMap<>());
    }

    private static Kind kind(Type type, String where, Map<Class<?>, RecordOf> known) {
        if (type instanceof ParameterizedType generic) {
            var item = generic.getActualTypeArguments()[0];
            if (generic.getRawType() == Page.class || generic.getRawType() == Slice.class) {
                return new RecordOf((Class<?>) generic.getRawType(), where, known, kind(item, where, known));
            }
            if (generic.getRawType() == List.class) return new ListOf(kind(item, where, known));
            if (generic.getRawType() == Map.class && item == String.class) return new MapOf(kind(generic.getActualTypeArguments()[1], where, known));
            if (generic.getRawType() == Optional.class) {
                var inner = kind(item, where, known);
                if (!(inner instanceof OptionalOf)) return new OptionalOf(inner);
            }
        }
        if (type instanceof Class<?> c) {
            if (c == Secret.class) {
                throw new IllegalStateException(where + " has type Secret. A Secret cannot be an argument or a result of an action or a step.");
            }
            if (known.containsKey(c)) return known.get(c);
            if (c == Json.class) return new AnyJson();
            if (c == Upload.class) return new UploadOf();
            if (c.isRecord() && c.getTypeParameters().length == 0) return new RecordOf(c, where, known, null);
            if (c.isEnum()) return enumeration(c);
            var boxed = MethodType.methodType(c).wrap().returnType();
            for (var scalar : SCALARS) {
                if (scalar.type == boxed) return scalar;
            }
        }
        throw new IllegalStateException(where + " has type " + type.getTypeName() + ", which Blade does not support. Use "
                + SCALARS.stream().map(scalar -> scalar.type.getSimpleName()).collect(Collectors.joining(", "))
                + ", Upload, Json, an enum, a record, List<T>, Map<String, T> or Optional<T>.");
    }

    /** The JSON a caller sent for a value of this kind, such as the values in a cursor. */
    public static Object fromCaller(Kind kind, Object json, String path) {
        return new ArgumentReader().value(kind, json, path);
    }

    /** What a column of the SQL fills in a value of the type: a field of a record, or all of a single value. */
    public static Kind columnKind(Class<?> type, String column) {
        if (!(KINDS.get(type) instanceof RecordOf record)) return KINDS.get(type);
        return record.fields.list.get(record.fields.names().indexOf(camelCase(column))).kind;
    }

    public static Object columnValue(Class<?> type, Object value, String column) {
        if (!(KINDS.get(type) instanceof RecordOf record)) return value;
        try {
            return record.accessors.get(record.fields.names().indexOf(camelCase(column))).invoke(value);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Cannot read '" + column + "' of " + record.fields.owner, e);
        }
    }

    /** A new array holds zeros, which saves a switch over the eight primitives. */
    private static Object zero(Class<?> type) {
        return type.isPrimitive() ? Array.get(Array.newInstance(type, 1), 0) : null;
    }

    // ---- JSON to Java

    /** A value that Blade itself recorded, perhaps for an older version of the program. A Problem says that it no longer fits. */
    public static Object fromRecord(Kind kind, Object json, String path) {
        return new RecordReader().value(kind, json, path);
    }

    /** One way through the JSON. Where it came from decides what a gap or an extra field means. */
    private abstract static class Reader {
        /** The value of a field the JSON does not have. */
        public abstract Object absent(Field field, String path);

        /** The value of JSON null, except for Optional. */
        public abstract Object empty(Kind kind, String path);

        public abstract void unknown(Fields fields, Object name, String prefix);

        public abstract Object readUpload(Object json, String path);

        public Object value(Kind kind, Object json, String path) {
            if (json == null && !(kind instanceof OptionalOf)) return empty(kind, path);
            return switch (kind) {
                case Scalar<?, ?> scalar -> parse(scalar, json, path);
                case OptionalOf optional -> Optional.ofNullable(json).map(value -> value(optional.item, value, path));
                case ListOf list -> {
                    if (!(json instanceof List<?> items)) throw wrong(path, "a list");
                    var values = new ArrayList<>(items.size());
                    for (var item : items) values.add(value(list.item, item, path + "[" + values.size() + "]"));
                    yield Collections.unmodifiableList(values);
                }
                case MapOf(var item) -> {
                    if (!(json instanceof Map<?, ?> map)) throw wrong(path, "an object");
                    var values = new LinkedHashMap<String, Object>(); // in the same order after a restart
                    map.forEach((name, one) -> values.put((String) name, value(item, one, path + "." + name)));
                    yield Collections.unmodifiableMap(values);
                }
                case AnyJson _ -> Bridge.newJson(json);
                case UploadOf _ -> readUpload(json, path);
                case RecordOf record -> {
                    if (!(json instanceof Map<?, ?> map)) throw wrong(path, "an object");
                    yield create(record, fields(record.fields, map, path + "."), path);
                }
                case ResponseOf _ -> throw new AssertionError("Response is not JSON");
            };
        }

        public Object[] fields(Fields fields, Map<?, ?> json, String prefix) {
            var names = fields.names();
            for (var name : json.keySet()) {
                if (!names.contains(name)) unknown(fields, name, prefix);
            }
            return fields.list.stream().map(field -> {
                var path = prefix + field.name;
                if (!json.containsKey(field.name)) return absent(field, path);
                var value = value(field.kind, json.get(field.name), path);
                if (value == null && field.zero != null) throw problem(path, "must not be null");
                return value;
            }).toArray();
        }
    }

    /** Sent by a caller, who should hear about every mistake: only Optional may be left out. */
    private static class ArgumentReader extends Reader {
        @Override
        public Object absent(Field field, String path) {
            return value(field.kind, null, path);
        }

        @Override
        public Object empty(Kind kind, String path) {
            throw problem(path, "is required");
        }

        @Override
        public void unknown(Fields fields, Object name, String prefix) {
            throw problem(prefix + name, "is unknown. " + fields.owner + " takes "
                    + (fields.list.isEmpty() ? "nothing" : String.join(", ", fields.names())));
        }

        @Override
        public Object readUpload(Object json, String path) {
            if (!(json instanceof String text)) throw wrong(path, "an uploaded file UUID");
            UUID id;
            try {
                id = parseUuid(text);
            } catch (RuntimeException e) {
                throw wrong(path, "an uploaded file UUID");
            }
            var store = Uploads.active();
            if (store == null) throw new IllegalStateException("Upload cannot be resolved without an active Blade server");
            return store.resolveForCaller(id, Uploads.CALLER.isBound() ? Uploads.CALLER.get() : Optional.empty());
        }
    }

    /** Written by Blade, which leaves nothing out and keeps null. So a gap or an extra field means that the code changed. */
    private static final class RecordReader extends Reader {
        @Override
        public Object absent(Field field, String path) {
            throw problem(path, "is not in the record");
        }

        @Override
        public Object empty(Kind kind, String path) {
            return null;
        }

        @Override
        public void unknown(Fields fields, Object name, String prefix) {
            throw new Problem("the record has '" + prefix + name + "', which " + fields.owner + " no longer has");
        }

        @Override
        public Object readUpload(Object json, String path) {
            return readStoredUpload(json, path);
        }
    }

    /** Sent by another service, which may say more than the program wants to know, snake_case field names, and money as a number. */
    private static final class ForeignReader extends ArgumentReader {
        @Override
        public Object value(Kind kind, Object json, String path) {
            boolean isPlainNumber = kind instanceof Scalar<?, ?> scalar && scalar.type == BigDecimal.class && json instanceof BigDecimal;
            return isPlainNumber ? json : super.value(kind, json, path);
        }

        @Override
        public Object[] fields(Fields fields, Map<?, ?> json, String prefix) {
            Map<String, Object> byCamel = null;
            var values = new Object[fields.list.size()];
            for (int i = 0; i < fields.list.size(); i++) {
                var field = fields.list.get(i);
                var path = prefix + field.name;
                Object raw;
                if (json.containsKey(field.name)) {
                    raw = json.get(field.name);
                } else {
                    if (byCamel == null) {
                        byCamel = new HashMap<>();
                        for (var entry : json.entrySet()) {
                            if (entry.getKey() instanceof String key && key.indexOf('_') >= 0) {
                                byCamel.putIfAbsent(camelCase(key), entry.getValue());
                            }
                        }
                    }
                    if (!byCamel.containsKey(field.name)) {
                        values[i] = absent(field, path);
                        continue;
                    }
                    raw = byCamel.get(field.name);
                }
                var value = value(field.kind, raw, path);
                if (value == null && field.zero != null) throw problem(path, "must not be null");
                values[i] = value;
            }
            return values;
        }

        @Override
        public void unknown(Fields fields, Object name, String prefix) {}

        @Override
        public Object readUpload(Object json, String path) {
            return readStoredUpload(json, path);
        }
    }

    private static Upload readStoredUpload(Object json, String path) {
        if (json instanceof String text) {
            UUID id;
            try {
                id = parseUuid(text);
            } catch (RuntimeException e) {
                throw wrong(path, "an uploaded file UUID");
            }
            var store = Uploads.active();
            if (store == null) return Bridge.newUpload(id, "file", "application/octet-stream", 0, null, null);
            return store.loadMetadata(id);
        }
        if (json instanceof Map<?, ?> map && map.get("id") instanceof String idText) {
            UUID id;
            try {
                id = parseUuid(idText);
            } catch (RuntimeException e) {
                throw wrong(path, "an Upload object");
            }
            var store = Uploads.active();
            if (store != null) return store.loadMetadata(id);
            String name = map.get("name") instanceof String s ? s : "file";
            String type = map.get("type") instanceof String s ? s : "application/octet-stream";
            long size = map.get("size") instanceof Number n ? n.longValue() : 0L;
            return Bridge.newUpload(id, name, type, size, null, null);
        }
        throw wrong(path, "an uploaded file UUID");
    }

    @SuppressWarnings("unchecked")
    public static <T> T fromForeign(Class<T> type, Object json) {
        return (T) new ForeignReader().value(KINDS.get(type), json, type.getSimpleName());
    }

    private static <J, T> T parse(Scalar<J, T> scalar, Object json, String path) {
        try {
            return scalar.parse.apply(scalar.json.cast(json));
        } catch (RuntimeException e) { // a cast or a parse that failed: either way the value does not fit
            throw wrong(path, scalar.expected);
        }
    }

    private static Object create(RecordOf record, Object[] values, String path) {
        try {
            return record.constructor.newInstance(values);
        } catch (InvocationTargetException e) {
            if (e.getCause() instanceof Problem problem) throw problem;
            var problem = wrong(path, "a valid " + record.fields.owner);
            problem.initCause(e.getCause());
            throw problem;
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("The constructor is accessible and a record is never abstract", e);
        }
    }

    public static Object fromQuery(Kind kind, List<String> texts, String path) {
        return switch (kind) {
            case ListOf list -> texts.stream().map(text -> fromQuery(list.item, List.of(text), path)).toList();
            case OptionalOf optional -> fromQuery(optional.item, texts, path);
            case MapOf _, AnyJson _, RecordOf _, ResponseOf _, UploadOf _ -> throw new AssertionError("Refused at startup");
            case Scalar<?, ?> scalar -> {
                if (texts.size() > 1) throw problem(path, "is given more than once");
                if (scalar.json == String.class) yield texts.getFirst();
                try {
                    yield JsonCodec.parse(texts.getFirst());
                } catch (Problem e) {
                    throw wrong(path, scalar.expected);
                }
            }
        };
    }

    private static Problem wrong(String path, String expected) {
        return problem(path, "must be " + expected);
    }

    private static Problem problem(String path, String text) {
        return Problems.of("'" + path + "' " + text, Optional.of(path));
    }

    private static String parseText(String text) {
        if (text.indexOf(0) >= 0) throw new IllegalArgumentException(); // Postgres cannot keep it
        return text;
    }

    /** JavaScript would round a larger one. */
    private static long parseLong(BigDecimal number) {
        if (number.abs().compareTo(MAX_LONG) > 0) throw new ArithmeticException();
        return number.longValueExact();
    }

    private static BigDecimal printLong(long value) {
        var number = BigDecimal.valueOf(value);
        if (number.abs().compareTo(MAX_LONG) > 0) {
            throw new IllegalStateException("A result or argument holds " + value + ", which JavaScript would round. Use a String.");
        }
        return number;
    }

    private static String printDecimal(BigDecimal number) {
        try {
            return JsonCodec.number(number.toString()).toString();
        } catch (Problem e) {
            throw new IllegalStateException("Cannot write a number as JSON: " + e.getMessage());
        }
    }

    private static double parseDouble(BigDecimal number) {
        double value = number.doubleValue();
        if (Double.isInfinite(value)) throw new ArithmeticException();
        return value;
    }

    private static UUID parseUuid(String text) {
        var id = UUID.fromString(text);
        if (!id.toString().equalsIgnoreCase(text)) throw new IllegalArgumentException(); // the JDK accepts 1-1-1-1-1
        return id;
    }

    private static Scalar<?, ?> enumeration(Class<?> type) {
        var constants = new LinkedHashMap<String, Enum<?>>();
        for (var constant : type.getEnumConstants()) constants.put(((Enum<?>) constant).name(), (Enum<?>) constant);
        var names = List.copyOf(constants.keySet());
        return new Scalar<>(Enum.class, String.class, JsonCodec.object("type", "string", "enum", names),
                "one of " + String.join(", ", names), name -> Objects.requireNonNull(constants.get(name)), Enum::name, Set.of(), type);
    }

    // ---- Java to JSON

    public static Object toJson(Kind kind, Object value) {
        if (value == null) return null;
        return switch (kind) {
            case Scalar<?, ?> scalar -> print(scalar, value);
            case OptionalOf optional -> toJson(optional.item, ((Optional<?>) value).orElse(null));
            case ListOf list -> {
                var items = new ArrayList<>();
                for (var item : (List<?>) value) items.add(toJson(list.item, item));
                yield items;
            }
            case MapOf(var item) -> {
                var json = new LinkedHashMap<String, Object>();
                ((Map<?, ?>) value).forEach((name, one) -> json.put((String) name, toJson(item, one)));
                yield json;
            }
            case AnyJson _ -> Bridge.jsonTree((Json) value);
            case UploadOf _ -> uploadToJson((Upload) value);
            case RecordOf record -> {
                var json = new LinkedHashMap<String, Object>();
                for (int i = 0; i < record.accessors.size(); i++) {
                    var field = record.fields.list.get(i);
                    try {
                        json.put(field.name, toJson(field.kind, record.accessors.get(i).invoke(value)));
                    } catch (ReflectiveOperationException e) {
                        throw new IllegalStateException("Cannot read '" + field.name + "' of " + record.fields.owner, e);
                    }
                }
                yield json;
            }
            case ResponseOf _ -> throw new AssertionError("Response is not JSON");
        };
    }

    /** For a value whose declared type is not known. */
    public static Object toJson(Object value) {
        return switch (value) {
            case null -> null;
            case Optional<?> optional -> toJson(optional.orElse(null));
            case List<?> list -> list.stream().map(Types::toJson).collect(ArrayList::new, ArrayList::add, ArrayList::addAll);
            case Map<?, ?> map -> {
                var json = new LinkedHashMap<String, Object>();
                map.forEach((name, item) -> json.put((String) name, toJson(item)));
                yield json;
            }
            case Enum<?> constant -> constant.name();
            case Json json -> Bridge.jsonTree(json);
            case Upload upload -> uploadToJson(upload);
            default -> toJson(KINDS.get(value.getClass()), value);
        };
    }

    private static Object uploadToJson(Upload upload) {
        var store = Uploads.active();
        if (store != null) {
            if (Uploads.SIGN_OUTPUT.isBound() && Boolean.TRUE.equals(Uploads.SIGN_OUTPUT.get())) {
                return store.toSignedJson(upload);
            }
            var owner = Uploads.CALLER.isBound() ? Uploads.CALLER.get() : Optional.<User>empty();
            return store.ensureStored(upload, owner).toString();
        }
        if (Bridge.uploadId(upload) != null) return Bridge.uploadId(upload).toString();
        return JsonCodec.object("name", upload.name(), "type", upload.type(), "size", upload.size());
    }

    private static <J, T> J print(Scalar<J, T> scalar, Object value) {
        return scalar.print.apply(scalar.type.cast(value));
    }

    private static BigDecimal printDouble(double value) {
        if (!Double.isFinite(value)) {
            throw new IllegalStateException("A result or argument holds " + value + ", which JSON cannot");
        }
        var number = new BigDecimal(Double.toString(value));
        return number.scale() < 0 && Math.abs(value) < 1e15 ? number.setScale(0) : number; // 10000000, not 1.0E+7
    }

    // ---- Java to and from a database column

    private static final ClassValue<Kind> KINDS = new ClassValue<>() {
        @Override
        protected Kind computeValue(Class<?> type) {
            return kind(type, "A value", new HashMap<>());
        }
    };

    /** Fails when Blade does not support this type. */
    public static Kind kindOf(Class<?> type) {
        return KINDS.get(type);
    }

    /** As Postgres writes it. It is sent without a type, so Postgres takes the one that the SQL needs. */
    public static String toColumn(Object value) {
        return switch (value) {
            case null -> null;
            case Optional<?> optional -> toColumn(optional.orElse(null));
            case Enum<?> constant -> constant.name();
            case Double number when !Double.isFinite(number) -> throw new IllegalStateException("A database value cannot be " + number);
            case String _, Integer _, Long _, Double _, BigDecimal _, Boolean _, Instant _, LocalDate _, UUID _ -> value.toString();
            case Upload upload -> {
                var store = Uploads.active();
                if (store != null) {
                    var owner = Uploads.CALLER.isBound() ? Uploads.CALLER.get() : Optional.<User>empty();
                    yield store.ensureStored(upload, owner).toString();
                }
                if (Bridge.uploadId(upload) != null) yield Bridge.uploadId(upload).toString();
                throw new IllegalStateException("Upload cannot be saved to the database without an active Blade server");
            }
            case List<?> list -> list.stream().map(Types::toColumn).map(Types::quote).collect(Collectors.joining(",", "{", "}"));
            case Json _, Map<?, ?> _, Record _ -> Json.write(value);
            default -> throw new IllegalStateException("A database value cannot be a " + value.getClass().getSimpleName());
        };
    }

    private static String quote(String item) {
        return item == null ? "NULL" : '"' + item.replace("\\", "\\\\").replace("\"", "\\\"") + '"';
    }

    /**
     * What a row must have to become one value of a type: for each column the Postgres types that fit, none meaning text.
     * A type that is not a record reads a single column, which is named "".
     */
    public static Map<String, Set<String>> columns(Class<?> type) {
        if (!(KINDS.get(type) instanceof RecordOf record)) return Map.of("", columnTypes(KINDS.get(type), type.getSimpleName()));
        var columns = new LinkedHashMap<String, Set<String>>();
        for (var field : record.fields.list) {
            columns.put(field.name, columnTypes(field.kind, "'" + field.name + "' of " + type.getSimpleName()));
        }
        return columns;
    }

    private static Set<String> columnTypes(Kind kind, String where) {
        return switch (kind) {
            case Scalar<?, ?> scalar -> scalar.columns;
            case UploadOf _ -> Set.of("uuid");
            case OptionalOf(var item) -> columnTypes(item, where);
            case ListOf(Scalar<?, ?> item) when item.columns.isEmpty() -> Set.of("_text", "_varchar");
            case ListOf(Scalar<?, ?> item) -> item.columns.stream().map(name -> "_" + name).collect(Collectors.toSet());
            case ListOf(UploadOf _) -> Set.of("_uuid");
            case RecordOf _, MapOf _, AnyJson _ -> JSON_COLUMNS;
            case ListOf _ -> throw new IllegalStateException(where + " does not fit in a column. Use a List of single values, or a record around it in a jsonb column.");
            case ResponseOf _ -> throw new AssertionError("Refused at startup");
        };
    }

    public static boolean fits(Set<String> types, String column) {
        return types.isEmpty() ? SCALARS.stream().noneMatch(scalar -> scalar.columns.contains(column)) && !column.startsWith("_")
                : types.contains(column);
    }

    /** As in starts_at and startsAt. */
    public static String camelCase(String column) {
        return UNDERSCORE.matcher(column).replaceAll(match -> match.group(1).toUpperCase(Locale.ROOT));
    }

    /** Turns the rows of one result into values. A column that the type does not have is left out: the tables may be newer. */
    public static final class Rows<T> {
        private final List<Field> fields;
        private final RecordOf record; // null when a single column is read
        private final int[] positions;

        public Rows(Class<T> type, List<String> columns) {
            record = KINDS.get(type) instanceof RecordOf found ? found : null;
            if (record == null) {
                fields = List.of(new Field(columns.getFirst(), KINDS.get(type), zero(type)));
                positions = new int[] {0};
                return;
            }
            fields = record.fields.list;
            var names = columns.stream().map(Types::camelCase).toList();
            positions = fields.stream().mapToInt(field -> names.indexOf(field.name)).toArray();
            if (Arrays.stream(positions).anyMatch(position -> position < 0)) {
                throw new IllegalStateException(type.getSimpleName() + " has " + record.fields.names() + " but the SQL returns " + columns);
            }
        }

        @SuppressWarnings("unchecked")
        public T read(ResultSet row) throws SQLException {
            var values = new Object[positions.length];
            try {
                for (int i = 0; i < values.length; i++) values[i] = fromColumn(fields.get(i), row, positions[i] + 1);
                return (T) (record == null ? values[0] : create(record, values, record.fields.owner));
            } catch (Problem e) { // the data is wrong, not what the caller sent
                throw new IllegalStateException("A database row does not fit: " + e.getMessage(), e);
            }
        }
    }

    private static Object fromColumn(Field field, ResultSet row, int position) throws SQLException {
        var item = field.kind instanceof OptionalOf(var inside) ? inside : field.kind;
        Object value = switch (item) {
            case Scalar<?, ?> scalar when scalar.columns.isEmpty() -> fromColumn(scalar, row.getString(position), field.name);
            case Scalar<?, ?> scalar when scalar.type == Instant.class -> {
                var time = row.getObject(position, OffsetDateTime.class);
                yield time == null ? null : time.toInstant();
            }
            case ListOf(Scalar<?, ?> scalar) -> {
                var array = row.getArray(position);
                yield array == null ? null : Arrays.stream((Object[]) array.getArray()).map(one -> fromColumn(scalar, one, field.name)).toList();
            }
            case ListOf(UploadOf _) -> {
                var array = row.getArray(position);
                yield array == null ? null : Arrays.stream((Object[]) array.getArray()).map(one -> uploadFromColumn(one, field.name)).toList();
            }
            case UploadOf _ -> uploadFromColumn(row.getObject(position), field.name);
            case Scalar<?, ?> scalar -> fromColumn(scalar, row.getObject(position), field.name);
            case RecordOf _, MapOf _, AnyJson _ -> {
                var json = row.getString(position);
                yield json == null ? null : new ForeignReader().value(item, JsonCodec.parse(json), field.name);
            }
            case ListOf _, OptionalOf _, ResponseOf _ -> throw new AssertionError("Refused at startup");
        };
        if (item != field.kind) return Optional.ofNullable(value);
        if (value == null && field.zero != null) throw problem(field.name, "is null; use Optional, make the column not null, or select coalesce(..., 0)");
        return value;
    }

    private static Upload uploadFromColumn(Object column, String name) {
        if (column == null) return null;
        UUID id = column instanceof UUID uuid ? uuid : parseUuid(column.toString());
        var store = Uploads.active();
        if (store == null) throw new IllegalStateException("Cannot read Upload column '" + name + "' without an active Blade server");
        return store.loadMetadata(id);
    }

    private static Object fromColumn(Scalar<?, ?> scalar, Object column, String name) {
        return switch (column) {
            case null -> null;
            case Object value when value.getClass() == scalar.type -> value;
            case java.sql.Date date -> date.toLocalDate();
            case java.sql.Timestamp time -> time.toInstant();
            case Number number when scalar.type == BigDecimal.class -> new BigDecimal(number.toString());
            case Long number when scalar.type == Integer.class && number == number.intValue() -> number.intValue();
            case Number number -> parse(scalar, new BigDecimal(number.toString()), name);
            default -> parse(scalar, column, name);
        };
    }

    // ---- JSON Schema, which also tells the page which inputs to draw

    private static Map<String, Object> schema(Fields fields, String path, Map<RecordOf, String> outer) {
        var properties = new LinkedHashMap<String, Object>();
        for (var field : fields.list) {
            var inside = path + "/properties/" + URLEncoder.encode(field.name, StandardCharsets.UTF_8);
            properties.put(field.name, schema(field.kind, inside, outer));
        }
        var required = fields.list.stream().filter(field -> !(field.kind instanceof OptionalOf)).map(Field::name).toList();
        return JsonCodec.object("type", "object", "properties", properties, "required", required, "additionalProperties", false);
    }

    /** Outer holds the records around this place. One that contains itself refers back to where it is described. */
    private static Map<String, Object> schema(Kind kind, String path, Map<RecordOf, String> outer) {
        return switch (kind) {
            case Scalar<?, ?> scalar -> scalar.schema;
            case OptionalOf optional -> schema(optional.item, path, outer);
            case ListOf list -> JsonCodec.object("type", "array", "items", schema(list.item, path + "/items", outer));
            case MapOf(var item) -> JsonCodec.object("type", "object", "additionalProperties", schema(item, path + "/additionalProperties", outer));
            case AnyJson _ -> JsonCodec.object();
            case UploadOf _ -> JsonCodec.object("type", "string", "format", "uuid");
            case RecordOf record -> {
                if (outer.containsKey(record)) yield JsonCodec.object("$ref", outer.get(record));
                outer.put(record, path);
                var schema = schema(record.fields, path, outer);
                outer.remove(record);
                yield schema;
            }
            case ResponseOf _ -> JsonCodec.object();
        };
    }
}
