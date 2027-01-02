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
            "ClientOptions", "CallOptions", "Page", "Slice", "Action", "Call", "User", "Me", "Session", "LoginResult", "LoginMethod", "Upload",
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
        var discovered = ActionTypes.of(clientActions);
        var typeNames = assignNames(discovered.enums, discovered.records.keySet());
        var usedNames = new HashSet<>(RESERVED_TYPES);
        usedNames.addAll(typeNames.values());

        var types = new StringBuilder();
        discovered.enums.stream()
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
        discovered.records.values().stream()
                .sorted(Comparator.comparing(r -> typeNames.get(r.type())))
                .forEach(r -> emitType(types, typeNames.get(r.type()), r.fields(), typeNames, false));

        // Reserve existing action input names before naming any new record input types.
        var actionInputs = new LinkedHashMap<String, Types.Fields>();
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
                input = ActionTypes.reserve(pascal(group) + pascal(action.method().getName()) + "Input", usedNames);
                actionInputs.put(input, action.fields());
            }
            api.append(entry(action, input, typeNames));
        }
        if (!group.isEmpty()) api.append("    },\n");

        var inputNames = discovered.inputNames(typeNames, usedNames);
        for (var record : discovered.uploadInputs) {
            emitType(types, inputNames.get(record.type()), record.fields(), inputNames, true);
        }
        actionInputs.forEach((name, fields) -> emitType(types, name, fields, inputNames, true));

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
            assigned.put(c, ActionTypes.reserve(base, used));
        }
        return assigned;
    }

    private static String qualifiedSimple(Class<?> type) {
        var parts = new ArrayList<String>();
        for (Class<?> c = type; c != null; c = c.getEnclosingClass()) parts.addFirst(c.getSimpleName());
        return String.join("_", parts);
    }

    private static void emitType(StringBuilder out, String type, Types.Fields fields, Map<Class<?>, String> typeNames, boolean forInput) {
        out.append("export type ").append(type).append(" = { ");
        for (int i = 0; i < fields.list().size(); i++) {
            if (i > 0) out.append("; ");
            var field = fields.list().get(i);
            var name = IDENTIFIER.matcher(field.name()).matches() ? field.name() : quote(field.name());
            if (field.kind() instanceof Types.OptionalOf optional) {
                out.append("readonly ").append(name).append("?: ")
                        .append(tsType(optional.item(), typeNames, forInput)).append(" | null");
            } else {
                out.append("readonly ").append(name).append(": ").append(tsType(field.kind(), typeNames, forInput));
            }
        }
        out.append(" };\n");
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
