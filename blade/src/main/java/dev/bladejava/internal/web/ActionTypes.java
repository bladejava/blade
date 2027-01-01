package dev.bladejava.internal.web;

import dev.bladejava.internal.model.Action;
import dev.bladejava.internal.model.Types;

import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The types reached from actions, shared by the TypeScript and OpenAPI generators. */
final class ActionTypes {
    final Set<Class<?>> enums = new HashSet<>();
    final Map<Class<?>, Types.RecordOf> records = new HashMap<>();
    boolean hasUploads;
    List<Types.RecordOf> uploadInputs = List.of();

    private ActionTypes() {}

    static ActionTypes of(Collection<Action> actions) {
        var types = new ActionTypes();
        for (var action : actions) types.collect(action.fields());
        // Only records used as inputs with an Upload somewhere inside need a second shape.
        if (types.hasUploads) {
            types.uploadInputs = types.records.values().stream()
                    .filter(record -> hasUpload(record.fields()))
                    .sorted(Comparator.comparing(record -> record.type().getName()))
                    .toList();
        }
        for (var action : actions) types.collect(action.result());
        return types;
    }

    /** Assign all names before emitting fields, so even recursive references use the input shape. */
    Map<Class<?>, String> inputNames(Map<Class<?>, String> names, Set<String> used) {
        if (uploadInputs.isEmpty()) return names;
        var inputs = new HashMap<>(names);
        for (var record : uploadInputs) {
            inputs.put(record.type(), reserve(names.get(record.type()) + "Input", used));
        }
        return inputs;
    }

    static String reserve(String base, Set<String> used) {
        var name = base;
        for (int i = 2; !used.add(name); i++) name = base + "_" + i;
        return name;
    }

    static boolean hasUpload(Types.Fields fields) {
        var types = new ActionTypes();
        types.collect(fields);
        return types.hasUploads;
    }

    private void collect(Types.Fields fields) {
        for (var field : fields.list()) collect(field.kind());
    }

    private void collect(Types.Kind kind) {
        switch (kind) {
            case Types.Scalar<?, ?> scalar -> {
                if (scalar.source().isEnum()) enums.add(scalar.source());
            }
            case Types.ListOf list -> collect(list.item());
            case Types.MapOf map -> collect(map.item());
            case Types.OptionalOf optional -> collect(optional.item());
            case Types.RecordOf record -> {
                if (record.generic() || records.putIfAbsent(record.type(), record) == null) collect(record.fields());
            }
            case Types.UploadOf _ -> hasUploads = true;
            case Types.AnyJson _, Types.ResponseOf _ -> {}
        }
    }
}
