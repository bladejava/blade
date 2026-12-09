package dev.bladejava.internal.web;

import dev.bladejava.internal.model.Uploads;

import dev.bladejava.Job;
import dev.bladejava.Who;
import dev.bladejava.internal.model.Action;
import dev.bladejava.internal.model.JsonCodec;
import dev.bladejava.internal.model.Types;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Generates an OpenAPI 3.1.0 document describing every action, route, schema, and authentication rule.
 */
public final class OpenApi {
    private static final Map<String, Object> ERROR_SCHEMA = JsonCodec.object(
            "type", "object",
            "properties", JsonCodec.object(
                    "error", JsonCodec.object("type", "string"),
                    "code", JsonCodec.object("type", "string"),
                    "field", JsonCodec.object("type", "string"),
                    "requestId", JsonCodec.object("type", "string")),
            "required", List.of("error", "code"),
            "additionalProperties", false);

    private static final Map<String, Object> JOB_REF_SCHEMA = JsonCodec.object(
            "type", "object",
            "properties", JsonCodec.object(
                    "job", JsonCodec.object("type", "integer"),
                    "state", JsonCodec.object("type", "string")),
            "required", List.of("job", "state"),
            "additionalProperties", false);

    private static final Map<String, Object> UPLOAD_SCHEMA = JsonCodec.object(
            "type", "object",
            "properties", JsonCodec.object(
                    "id", JsonCodec.object("type", "string", "format", "uuid"),
                    "name", JsonCodec.object("type", "string"),
                    "type", JsonCodec.object("type", "string"),
                    "size", JsonCodec.object("type", "integer"),
                    "url", JsonCodec.object("type", "string")),
            "required", List.of("id", "name", "type", "size", "url"),
            "additionalProperties", false);

    private OpenApi() {}

    public static String generate(String title, String version, Collection<Action> actions) {
        var records = new LinkedHashMap<Class<?>, Types.RecordOf>();
        boolean hasJobs = false;
        boolean[] hasUploads = {false};
        for (var action : actions) {
            if (action.isJob()) hasJobs = true;
            for (var field : action.fields().list()) collectRecords(field.kind(), records, hasUploads);
            collectRecords(action.result(), records, hasUploads);
        }

        var recordNames = assignRecordNames(records.keySet());
        var schemas = new LinkedHashMap<String, Object>();
        records.values().stream()
                .sorted(Comparator.comparing(r -> recordNames.get(r.type())))
                .forEach(r -> schemas.put(recordNames.get(r.type()), fieldsSchema(r.fields(), recordNames, true)));
        schemas.put("BladeError", ERROR_SCHEMA);
        if (hasJobs) schemas.put("BladeJobRef", JOB_REF_SCHEMA);
        if (hasUploads[0]) schemas.put("BladeUpload", UPLOAD_SCHEMA);

        var paths = new LinkedHashMap<String, Object>();
        for (var action : actions) {
            var route = action.route();
            @SuppressWarnings("unchecked")
            var pathItem = (Map<String, Object>) paths.computeIfAbsent(route.template(), _ -> new LinkedHashMap<String, Object>());
            pathItem.put(route.method().toLowerCase(Locale.ROOT), operation(action, recordNames));
        }

        var securitySchemes = JsonCodec.object(
                "bearerAuth", JsonCodec.object("type", "http", "scheme", "bearer"),
                "cookieAuth", JsonCodec.object("type", "apiKey", "in", "cookie", "name", "blade"));

        return JsonCodec.print(JsonCodec.object(
                "openapi", "3.1.0",
                "info", JsonCodec.object("title", title, "version", version),
                "paths", paths,
                "components", JsonCodec.object("schemas", schemas, "securitySchemes", securitySchemes)));
    }

    private static Map<String, Object> operation(Action action, Map<Class<?>, String> recordNames) {
        var op = new LinkedHashMap<String, Object>();
        op.put("operationId", action.tool());
        op.put("tags", List.of(action.group()));
        if (!action.about().isEmpty()) op.put("summary", action.about());

        var parameters = new ArrayList<Map<String, Object>>();
        for (var paramName : action.route().paramNames()) {
            var field = action.fields().list().stream().filter(f -> f.name().equals(paramName)).findFirst().orElseThrow();
            parameters.add(JsonCodec.object(
                    "name", paramName,
                    "in", "path",
                    "required", true,
                    "schema", schema(field.kind(), recordNames, false)));
        }
        if (action.route().method().equals("GET")) {
            for (var field : action.nonPathFields().list()) {
                boolean required = !(field.kind() instanceof Types.OptionalOf || field.kind() instanceof Types.ListOf);
                parameters.add(JsonCodec.object(
                        "name", field.name(),
                        "in", "query",
                        "required", required,
                        "schema", schema(field.kind(), recordNames, false)));
            }
        }
        if (!parameters.isEmpty()) op.put("parameters", parameters);

        if (!action.route().method().equals("GET")) {
            if (action.isWebhook()) {
                op.put("requestBody", JsonCodec.object(
                        "required", true,
                        "content", JsonCodec.object("application/octet-stream", JsonCodec.object("schema", JsonCodec.object("type", "string")))));
            } else if (!action.nonPathFields().list().isEmpty() || !action.route().method().equals("DELETE")) {
                op.put("requestBody", JsonCodec.object(
                        "required", true,
                        "content", JsonCodec.object("application/json", JsonCodec.object("schema", fieldsSchema(action.nonPathFields(), recordNames, false)))));
            }
        }

        var responses = new LinkedHashMap<String, Object>();
        if (action.result() == Types.NOTHING) {
            responses.put("204", JsonCodec.object("description", "No Content"));
        } else if (action.returnsResponse() || action.returnsDirectFile()) {
            responses.put("200", JsonCodec.object("description", action.returnsDirectFile() ? "File download" : "Custom HTTP response"));
        } else {
            responses.put("200", JsonCodec.object(
                    "description", "OK",
                    "content", JsonCodec.object("application/json", JsonCodec.object("schema", schema(action.result(), recordNames, true)))));
        }
        if (action.isJob()) {
            responses.put("202", JsonCodec.object(
                    "description", "Job accepted",
                    "content", JsonCodec.object("application/json", JsonCodec.object("schema", JsonCodec.object("$ref", "#/components/schemas/BladeJobRef")))));
        }
        responses.put("400", JsonCodec.object(
                "description", "Bad request or business problem",
                "content", JsonCodec.object("application/json", JsonCodec.object("schema", JsonCodec.object("$ref", "#/components/schemas/BladeError")))));
        if (action.who() != Who.EVERYONE) {
            responses.put("401", JsonCodec.object("description", "Authentication required"));
            responses.put("403", JsonCodec.object("description", "Forbidden"));
        }
        op.put("responses", responses);

        if (action.who() == Who.EVERYONE) {
            op.put("security", List.of());
        } else {
            op.put("security", List.of(JsonCodec.object("bearerAuth", List.of()), JsonCodec.object("cookieAuth", List.of())));
        }
        return op;
    }

    private static Map<String, Object> fieldsSchema(Types.Fields fields, Map<Class<?>, String> recordNames, boolean forOutput) {
        var properties = new LinkedHashMap<String, Object>();
        var required = new ArrayList<String>();
        for (var field : fields.list()) {
            properties.put(field.name(), schema(field.kind(), recordNames, forOutput));
            if (!(field.kind() instanceof Types.OptionalOf)) required.add(field.name());
        }
        return JsonCodec.object(
                "type", "object",
                "properties", properties,
                "required", required,
                "additionalProperties", false);
    }

    private static Map<String, Object> schema(Types.Kind kind, Map<Class<?>, String> recordNames, boolean forOutput) {
        return switch (kind) {
            case Types.Scalar<?, ?> scalar -> scalar.schema();
            case Types.OptionalOf optional -> schema(optional.item(), recordNames, forOutput);
            case Types.ListOf list -> JsonCodec.object("type", "array", "items", schema(list.item(), recordNames, forOutput));
            case Types.MapOf map -> JsonCodec.object("type", "object", "additionalProperties", schema(map.item(), recordNames, forOutput));
            case Types.AnyJson _ -> JsonCodec.object();
            case Types.UploadOf _ -> forOutput ? JsonCodec.object("$ref", "#/components/schemas/BladeUpload") : JsonCodec.object("type", "string", "format", "uuid");
            case Types.RecordOf record when record.generic() -> fieldsSchema(record.fields(), recordNames, forOutput);
            case Types.RecordOf record -> JsonCodec.object("$ref", "#/components/schemas/" + recordNames.get(record.type()));
            case Types.ResponseOf _ -> JsonCodec.object();
        };
    }

    private static void collectRecords(Types.Kind kind, Map<Class<?>, Types.RecordOf> records, boolean[] hasUploads) {
        switch (kind) {
            case Types.ListOf list -> collectRecords(list.item(), records, hasUploads);
            case Types.MapOf map -> collectRecords(map.item(), records, hasUploads);
            case Types.OptionalOf optional -> collectRecords(optional.item(), records, hasUploads);
            case Types.UploadOf _ -> hasUploads[0] = true;
            case Types.RecordOf record -> {
                if (record.generic() || records.putIfAbsent(record.type(), record) == null) {
                    for (var field : record.fields().list()) collectRecords(field.kind(), records, hasUploads);
                }
            }
            case Types.Scalar<?, ?> _, Types.AnyJson _, Types.ResponseOf _ -> {}
        }
    }

    private static Map<Class<?>, String> assignRecordNames(Set<Class<?>> records) {
        var sorted = records.stream().sorted(Comparator.comparing(Class::getName)).toList();
        var counts = new HashMap<String, Integer>();
        for (var c : sorted) counts.merge(c.getSimpleName(), 1, Integer::sum);

        var assigned = new LinkedHashMap<Class<?>, String>();
        var used = new HashSet<>(Set.of("BladeError", "BladeJobRef", "BladeUpload"));
        for (var c : sorted) {
            var base = counts.get(c.getSimpleName()) == 1 && !used.contains(c.getSimpleName())
                    ? c.getSimpleName()
                    : c.getName().replace('.', '_').replace('$', '_');
            var name = base;
            for (int i = 2; used.contains(name); i++) name = base + "_" + i;
            used.add(name);
            assigned.put(c, name);
        }
        return assigned;
    }
}
