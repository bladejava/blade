package dev.bladejava.internal.web;

import dev.bladejava.Page;
import dev.bladejava.Response;
import dev.bladejava.Slice;
import dev.bladejava.Upload;
import dev.bladejava.User;
import dev.bladejava.internal.model.Action;
import dev.bladejava.internal.model.Call;
import dev.bladejava.internal.model.JsonCodec;
import dev.bladejava.internal.model.Types;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Generates {@code blade.ts} from the discovered {@link Action}s and their record/enum types. The runtime around them
 * is the resource {@code client.ts}, plain TypeScript without dependencies. Beside it, {@code blade.react.ts} is the
 * resource {@code client.react.ts}, the same for every project.
 */
public final class ClientCode {
    private static final Pattern IDENTIFIER = Pattern.compile("[a-zA-Z_$][a-zA-Z0-9_$]*");
    /** The names that client.ts itself declares or uses. A record with one of them gets its outer class in front. */
    private static final Set<String> RESERVED_TYPES = Set.of(
            "ClientOptions", "CallOptions", "Page", "Slice", "Action", "Call", "User", "Me", "Session", "LoginMethod", "Upload",
            "JobState", "JobRef", "JobStep", "JobSummary", "Question", "JobProgress", "BladeError",
            "AbortController", "AbortSignal", "Array", "AsyncGenerator", "Blob", "Date", "Element", "Error", "File",
            "HTMLAnchorElement", "Math", "Object", "Promise", "Record", "RequestInit", "Response", "TextDecoder", "URLSearchParams");

    private ClientCode() {}

    /** Writes {@code out}; and its React sibling, when there is one to keep up to date. */
    public static void write(Path out, Collection<Action> actions) throws IOException {
        if (out.getParent() != null) Files.createDirectories(out.getParent());
        update(out, generate(actions));
        var name = out.getFileName().toString().replaceFirst("\\.tsx?$", "");
        var react = out.resolveSibling(name + ".react.ts");
        if (Files.isRegularFile(react)) update(react, resource("client.react.ts").replace("\"./blade\"", quote("./" + name)));
    }

    private static void update(Path file, String content) throws IOException {
        if (Files.isRegularFile(file) && Files.readString(file, StandardCharsets.UTF_8).equals(content)) return;
        Files.writeString(file, content, StandardCharsets.UTF_8);
    }

    private static String resource(String name) {
        try (var in = ClientCode.class.getResourceAsStream(name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static String generate(Collection<Action> actions) {
        var clientActions = actions.stream().filter(a -> !a.isWebhook()).toList();
        var discoveredEnums = new LinkedHashSet<Class<?>>();
        var discoveredRecords = new LinkedHashMap<Class<?>, Types.RecordOf>();
        for (var action : clientActions) {
            for (var field : action.fields().list()) collect(field.kind(), discoveredEnums, discoveredRecords);
            collect(action.result(), discoveredEnums, discoveredRecords);
        }

        var typeNames = assignNames(discoveredEnums, discoveredRecords.keySet());
        var usedNames = new HashSet<>(RESERVED_TYPES);
        usedNames.addAll(typeNames.values());

        var types = new StringBuilder();
        discoveredEnums.stream()
                .sorted(Comparator.comparing(typeNames::get))
                .forEach(e -> {
                    types.append("export type ").append(typeNames.get(e)).append(" = ");
                    var constants = e.getEnumConstants();
                    for (int i = 0; i < constants.length; i++) {
                        if (i > 0) types.append(" | ");
                        types.append(quote(((Enum<?>) constants[i]).name()));
                    }
                    types.append(";\n");
                });
        discoveredRecords.values().stream()
                .sorted(Comparator.comparing(r -> typeNames.get(r.type())))
                .forEach(r -> {
                    types.append("export type ").append(typeNames.get(r.type())).append(" = { ");
                    emitFields(types, r.fields().list(), typeNames, false);
                    types.append(" };\n");
                });

        var api = new StringBuilder();
        var group = "";
        for (var action : clientActions.stream().sorted(Comparator.comparing(Action::group)).toList()) {
            if (!action.group().equals(group)) {
                if (!group.isEmpty()) api.append("    },\n");
                group = action.group();
                api.append("    ").append(group).append(": {\n");
            }
            var input = "";
            if (!action.fields().list().isEmpty()) {
                input = uniqueName(pascal(group) + pascal(action.method().getName()) + "Input", usedNames);
                usedNames.add(input);
                types.append("export type ").append(input).append(" = { ");
                emitFields(types, action.fields().list(), typeNames, true);
                types.append(" };\n");
            }
            api.append(entry(action, input, typeNames));
        }
        if (!group.isEmpty()) api.append("    },\n");

        return resource("client.ts").replace("//@types\n", types).replace("//@api\n", api);
    }

    /** One line of {@code api.items}, such as {@code list: call<Item[]>("items.list", "read", "GET /api/items/list"),}. */
    private static String entry(Action action, String input, Map<Class<?>, String> typeNames) {
        boolean raw = action.returnsResponse() || action.returnsDirectFile();
        var result = raw ? "globalThis.Response" : tsType(action.result(), typeNames, false);
        if (action.isJob()) result += " | JobRef";
        var function = input.isEmpty() ? "call<" + result + ">" : "action<" + input + ", " + result + ">";
        var route = action.route().method() + " " + action.route().template();
        return "      " + action.method().getName() + ": " + function + "(" + quote(action.name()) + ", "
                + quote(action.write() ? "write" : "read") + ", " + quote(route) + (raw ? ", \"raw\"" : "") + "),\n";
    }

    private static void collect(Types.Kind kind, Set<Class<?>> enums, Map<Class<?>, Types.RecordOf> records) {
        switch (kind) {
            case Types.Scalar<?, ?> scalar -> {
                if (scalar.source().isEnum()) enums.add(scalar.source());
            }
            case Types.ListOf list -> collect(list.item(), enums, records);
            case Types.MapOf map -> collect(map.item(), enums, records);
            case Types.OptionalOf optional -> collect(optional.item(), enums, records);
            case Types.RecordOf record -> {
                if (record.generic() || records.putIfAbsent(record.type(), record) == null) {
                    for (var field : record.fields().list()) collect(field.kind(), enums, records);
                }
            }
            case Types.AnyJson _, Types.ResponseOf _, Types.UploadOf _ -> {}
        }
    }

    private static Map<Class<?>, String> assignNames(Set<Class<?>> enums, Set<Class<?>> records) {
        var all = new ArrayList<Class<?>>();
        all.addAll(enums);
        all.addAll(records);
        all.sort(Comparator.comparing(Class::getName));
        var simpleCounts = new HashMap<String, Integer>();
        for (var c : all) simpleCounts.merge(c.getSimpleName(), 1, Integer::sum);

        var assigned = new LinkedHashMap<Class<?>, String>();
        var used = new HashSet<>(RESERVED_TYPES);
        for (var c : all) {
            var base = simpleCounts.get(c.getSimpleName()) == 1 && !RESERVED_TYPES.contains(c.getSimpleName())
                    ? c.getSimpleName()
                    : qualifiedSimple(c);
            var name = uniqueName(base, used);
            used.add(name);
            assigned.put(c, name);
        }
        return assigned;
    }

    private static String qualifiedSimple(Class<?> type) {
        var parts = new ArrayList<String>();
        for (Class<?> c = type; c != null; c = c.getEnclosingClass()) parts.addFirst(c.getSimpleName());
        return String.join("_", parts);
    }

    private static String uniqueName(String base, Set<String> used) {
        if (!used.contains(base)) return base;
        for (int i = 2; ; i++) {
            var candidate = base + "_" + i;
            if (!used.contains(candidate)) return candidate;
        }
    }

    private static void emitFields(StringBuilder out, List<Types.Field> fields, Map<Class<?>, String> typeNames, boolean forInput) {
        for (int i = 0; i < fields.size(); i++) {
            if (i > 0) out.append("; ");
            var field = fields.get(i);
            var name = IDENTIFIER.matcher(field.name()).matches() ? field.name() : quote(field.name());
            if (field.kind() instanceof Types.OptionalOf optional) {
                out.append("readonly ").append(name).append("?: ")
                        .append(tsType(optional.item(), typeNames, forInput)).append(" | null");
            } else {
                out.append("readonly ").append(name).append(": ").append(tsType(field.kind(), typeNames, forInput));
            }
        }
    }

    private static String tsType(Types.Kind kind, Map<Class<?>, String> typeNames, boolean forInput) {
        return switch (kind) {
            case Types.Scalar<?, ?> scalar -> {
                if (scalar == Types.NOTHING) yield "void";
                var source = scalar.source();
                if (source.isEnum()) yield typeNames.get(source);
                if (source == Integer.class || source == Long.class || source == Double.class) yield "number";
                if (source == Boolean.class) yield "boolean";
                yield "string"; // String, BigDecimal, LocalDate, Instant, UUID
            }
            case Types.OptionalOf optional -> tsType(optional.item(), typeNames, forInput) + " | null";
            case Types.ListOf list -> {
                var item = tsType(list.item(), typeNames, forInput);
                yield (item.contains(" ") ? "(" + item + ")" : item) + "[]";
            }
            case Types.MapOf map -> "Record<string, " + tsType(map.item(), typeNames, forInput) + ">";
            case Types.RecordOf record when record.generic() ->
                    record.type().getSimpleName() + "<" + tsType(((Types.ListOf) record.fields().list().getFirst().kind()).item(), typeNames, forInput) + ">";
            case Types.RecordOf record -> typeNames.get(record.type());
            case Types.AnyJson _ -> "unknown";
            case Types.UploadOf _ -> forInput ? "File | string" : "Upload";
            case Types.ResponseOf _ -> "globalThis.Response";
        };
    }

    private static String pascal(String name) {
        if (name.isEmpty()) return name;
        return Character.toUpperCase(name.charAt(0)) + name.substring(1);
    }

    private static String quote(String s) {
        return JsonCodec.print(s);
    }
}
