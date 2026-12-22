package com.diploma.platform.research.openapi;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * Deterministic OpenAPI 3 document → ApiModel mapping (no LLM).
 */
@Component
public class OpenApiToApiModelParser {

    private static final List<String> HTTP_METHODS = List.of(
            "get", "post", "put", "patch", "delete", "head", "options");

    private final ObjectMapper yamlMapper = new ObjectMapper(new YAMLFactory());
    private final ObjectMapper jsonMapper;

    public OpenApiToApiModelParser(ObjectMapper jsonMapper) {
        this.jsonMapper = jsonMapper;
    }

    public ObjectNode parse(String openapiDocument) {
        JsonNode root;
        try {
            root = yamlMapper.readTree(openapiDocument);
        } catch (Exception yamlError) {
            try {
                root = jsonMapper.readTree(openapiDocument);
            } catch (Exception jsonError) {
                throw badRequest("openapiInline must be valid YAML or JSON OpenAPI");
            }
        }
        if (root == null || !root.isObject()) {
            throw badRequest("OpenAPI document must be an object");
        }
        return toApiModel(root);
    }

    ObjectNode toApiModel(JsonNode root) {
        ObjectNode model = jsonMapper.createObjectNode();
        ObjectNode api = model.putObject("api");

        JsonNode info = root.path("info");
        String title = text(info, "title");
        if (title == null || title.isBlank()) {
            throw badRequest("OpenAPI info.title is required");
        }
        api.put("title", title.trim());
        if (info.hasNonNull("description")) {
            api.put("description", info.get("description").asText().trim());
        } else {
            api.putNull("description");
        }

        String baseUrl = firstServerUrl(root);
        if (baseUrl == null || baseUrl.isBlank()) {
            baseUrl = firstPathServerUrl(root.path("paths"));
        }
        if (baseUrl == null || baseUrl.isBlank()) {
            throw badRequest("OpenAPI servers[0].url is required");
        }
        api.put("baseUrl", stripTrailingSlash(baseUrl.trim()));
        api.putNull("docsUrl");

        Map<String, ObjectNode> authSchemes = parseSecuritySchemes(root.path("components").path("securitySchemes"));
        ArrayNode authArray = model.putArray("authSchemes");
        for (ObjectNode scheme : authSchemes.values()) {
            authArray.add(scheme);
        }

        ArrayNode operations = model.putArray("operations");
        JsonNode paths = root.path("paths");
        if (!paths.isObject() || paths.isEmpty()) {
            throw badRequest("OpenAPI paths must contain at least one path");
        }

        Iterator<Map.Entry<String, JsonNode>> pathFields = paths.fields();
        while (pathFields.hasNext()) {
            Map.Entry<String, JsonNode> pathEntry = pathFields.next();
            String path = pathEntry.getKey();
            JsonNode pathItem = pathEntry.getValue();
            if (pathItem == null || !pathItem.isObject()) {
                continue;
            }
            for (String method : HTTP_METHODS) {
                JsonNode operation = pathItem.get(method);
                if (operation == null || !operation.isObject()) {
                    continue;
                }
                ObjectNode parsed = parseOperation(
                        root,
                        path,
                        method.toUpperCase(Locale.ROOT),
                        operation,
                        authSchemes,
                        root.path("security"));
                String serverUrl = firstNonBlank(firstServerUrl(operation), firstServerUrl(pathItem));
                if (serverUrl != null) {
                    parsed.put("serverUrl", stripTrailingSlash(serverUrl.trim()));
                }
                operations.add(parsed);
            }
        }

        if (operations.isEmpty()) {
            throw badRequest("OpenAPI produced no operations");
        }

        ArrayNode warnings = model.putArray("warnings");
        warnings.add("Parsed from OpenAPI; docsUrl not set by deterministic parser");
        model.put("confidence", 0.9);
        return model;
    }

    private ObjectNode parseOperation(
            JsonNode root,
            String path,
            String method,
            JsonNode operation,
            Map<String, ObjectNode> authSchemes,
            JsonNode rootSecurity) {
        ObjectNode out = jsonMapper.createObjectNode();
        String operationId = text(operation, "operationId");
        if (operationId == null || operationId.isBlank()) {
            operationId = method.toLowerCase(Locale.ROOT) + path.replaceAll("[^a-zA-Z0-9]+", "_");
        }
        out.put("id", operationId);
        out.put("method", method);
        out.put("path", path);
        putNullableText(out, "summary", text(operation, "summary"));
        putNullableText(out, "description", text(operation, "description"));

        ArrayNode parameters = out.putArray("parameters");
        addParameters(parameters, operation.path("parameters"));
        addParameters(parameters, root.path("paths").path(path).path("parameters"));
        addRequestBodyParameters(parameters, root, operation.path("requestBody"));

        ArrayNode authRefs = out.putArray("auth");
        JsonNode security = operation.has("security") ? operation.get("security") : rootSecurity;
        if (security != null && security.isArray()) {
            for (JsonNode req : security) {
                if (!req.isObject()) {
                    continue;
                }
                Iterator<String> names = req.fieldNames();
                while (names.hasNext()) {
                    String schemeId = names.next();
                    if (authSchemes.containsKey(schemeId)) {
                        authRefs.add(schemeId);
                    }
                }
            }
        }

        JsonNode responses = operation.path("responses");
        JsonNode okSchema = resolveResponseSchema(root, responses.path("200"));
        if (okSchema == null) {
            okSchema = resolveResponseSchema(root, responses.path("201"));
        }
        if (okSchema != null) {
            out.set("responseSchema", okSchema);
        } else {
            out.putNull("responseSchema");
        }

        ArrayNode errorCodes = out.putArray("errorCodes");
        if (responses.isObject()) {
            Iterator<Map.Entry<String, JsonNode>> respFields = responses.fields();
            while (respFields.hasNext()) {
                Map.Entry<String, JsonNode> entry = respFields.next();
                int status;
                try {
                    status = Integer.parseInt(entry.getKey());
                } catch (NumberFormatException ignored) {
                    continue;
                }
                if (status < 400) {
                    continue;
                }
                ObjectNode error = errorCodes.addObject();
                error.put("httpStatus", status);
                error.put("class", classifyHttpError(status));
                String note = text(entry.getValue(), "description");
                if (note != null) {
                    error.put("note", note);
                } else {
                    error.putNull("note");
                }
            }
        }

        out.putNull("rateLimitHint");
        out.put("connectorCandidate", connectorCandidate(method));
        out.put("confidence", 0.9);
        return out;
    }

    private void addRequestBodyParameters(ArrayNode target, JsonNode root, JsonNode requestBody) {
        if (requestBody == null || requestBody.isMissingNode() || requestBody.isNull()) {
            return;
        }
        JsonNode resolvedBody = resolveRef(root, requestBody);
        if (resolvedBody == null || !resolvedBody.isObject()) {
            return;
        }
        JsonNode schema = resolvedBody.path("content").path("application/json").path("schema");
        if (schema.isMissingNode() || schema.isNull()) {
            return;
        }
        JsonNode resolvedSchema = resolveRef(root, schema);
        if (resolvedSchema == null || !resolvedSchema.path("properties").isObject()) {
            return;
        }
        boolean bodyRequired = resolvedBody.path("required").asBoolean(false);
        JsonNode requiredFields = resolvedSchema.path("required");
        Iterator<Map.Entry<String, JsonNode>> fields = resolvedSchema.path("properties").fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> entry = fields.next();
            ObjectNode parameter = target.addObject();
            parameter.put("name", entry.getKey());
            parameter.put("in", "body");
            boolean required = bodyRequired && containsText(requiredFields, entry.getKey());
            parameter.put("required", required || bodyRequired && !requiredFields.isArray());
            parameter.putNull("description");
            if (entry.getValue() != null && entry.getValue().isObject()) {
                parameter.set("schema", entry.getValue().deepCopy());
            } else {
                parameter.putNull("schema");
            }
        }
    }

    private static boolean containsText(JsonNode array, String value) {
        if (array == null || !array.isArray()) {
            return false;
        }
        for (JsonNode item : array) {
            if (value.equals(item.asText())) {
                return true;
            }
        }
        return false;
    }

    private void addParameters(ArrayNode target, JsonNode parametersNode) {
        if (parametersNode == null || !parametersNode.isArray()) {
            return;
        }
        for (JsonNode parameter : parametersNode) {
            if (parameter == null || !parameter.isObject()) {
                continue;
            }
            String name = text(parameter, "name");
            String in = text(parameter, "in");
            if (name == null || in == null) {
                continue;
            }
            ObjectNode p = target.addObject();
            p.put("name", name);
            p.put("in", in);
            p.put("required", parameter.path("required").asBoolean(false));
            putNullableText(p, "description", text(parameter, "description"));
            putNullableText(p, "example", text(parameter, "example"));
            JsonNode schema = parameter.path("schema");
            putNullableText(p, "default", firstNonBlank(scalar(parameter, "default"), scalar(schema, "default")));
            if (parameter.has("schema") && parameter.get("schema").isObject()) {
                p.set("schema", parameter.get("schema").deepCopy());
            } else {
                p.putNull("schema");
            }
        }
    }

    private Map<String, ObjectNode> parseSecuritySchemes(JsonNode schemesNode) {
        Map<String, ObjectNode> result = new LinkedHashMap<>();
        if (schemesNode == null || !schemesNode.isObject()) {
            return result;
        }
        Iterator<Map.Entry<String, JsonNode>> fields = schemesNode.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> entry = fields.next();
            JsonNode scheme = entry.getValue();
            ObjectNode out = jsonMapper.createObjectNode();
            out.put("id", entry.getKey());
            String type = text(scheme, "type");
            if ("http".equalsIgnoreCase(type)) {
                String schemeName = text(scheme, "scheme");
                if ("bearer".equalsIgnoreCase(schemeName)) {
                    out.put("type", "bearer");
                } else if ("basic".equalsIgnoreCase(schemeName)) {
                    out.put("type", "basic");
                } else {
                    out.put("type", "unknown");
                }
                out.putNull("in");
                out.putNull("name");
            } else if ("apiKey".equalsIgnoreCase(type)) {
                out.put("type", "apiKey");
                putNullableText(out, "in", text(scheme, "in"));
                putNullableText(out, "name", text(scheme, "name"));
            } else if ("oauth2".equalsIgnoreCase(type)) {
                out.put("type", "oauth2");
                out.putNull("in");
                out.putNull("name");
            } else {
                out.put("type", "unknown");
                out.putNull("in");
                out.putNull("name");
            }
            String hint = entry.getKey().replaceAll("([a-z])([A-Z])", "$1_$2").toUpperCase(Locale.ROOT);
            if (!hint.endsWith("_KEY") && !hint.endsWith("_TOKEN")) {
                hint = hint + "_API_KEY";
            }
            out.put("secretRefHint", hint);
            result.put(entry.getKey(), out);
        }
        return result;
    }

    private JsonNode resolveResponseSchema(JsonNode root, JsonNode response) {
        if (response == null || response.isMissingNode() || !response.isObject()) {
            return null;
        }
        JsonNode schema = response.path("content").path("application/json").path("schema");
        if (schema.isMissingNode() || schema.isNull()) {
            return null;
        }
        return resolveRef(root, schema);
    }

    private JsonNode resolveRef(JsonNode root, JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return null;
        }
        if (node.has("$ref")) {
            String ref = node.get("$ref").asText();
            if (!ref.startsWith("#/")) {
                throw badRequest("Only local OpenAPI $ref supported: " + ref);
            }
            JsonNode resolved = pointer(root, ref.substring(1));
            if (resolved == null || resolved.isMissingNode()) {
                throw badRequest("Unresolved $ref: " + ref);
            }
            return resolveRef(root, resolved);
        }
        if (node.isObject()) {
            ObjectNode copy = jsonMapper.createObjectNode();
            Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> entry = fields.next();
                if ("properties".equals(entry.getKey()) && entry.getValue().isObject()) {
                    ObjectNode props = copy.putObject("properties");
                    Iterator<Map.Entry<String, JsonNode>> propFields = entry.getValue().fields();
                    while (propFields.hasNext()) {
                        Map.Entry<String, JsonNode> prop = propFields.next();
                        JsonNode resolved = resolveRef(root, prop.getValue());
                        if (resolved != null) {
                            props.set(prop.getKey(), resolved);
                        }
                    }
                } else if ("items".equals(entry.getKey())) {
                    JsonNode resolved = resolveRef(root, entry.getValue());
                    if (resolved != null) {
                        copy.set("items", resolved);
                    }
                } else if (!"$ref".equals(entry.getKey())) {
                    copy.set(entry.getKey(), entry.getValue().deepCopy());
                }
            }
            return copy;
        }
        return node.deepCopy();
    }

    private static JsonNode pointer(JsonNode root, String jsonPointer) {
        String[] parts = jsonPointer.split("/");
        JsonNode current = root;
        for (String part : parts) {
            if (part.isEmpty()) {
                continue;
            }
            String decoded = part.replace("~1", "/").replace("~0", "~");
            current = current.get(decoded);
            if (current == null) {
                return null;
            }
        }
        return current;
    }

    private static String connectorCandidate(String method) {
        if ("GET".equals(method)) {
            return "polling";
        }
        if ("POST".equals(method)) {
            return "webhook";
        }
        return "none";
    }

    private static String classifyHttpError(int status) {
        if (status == 401 || status == 403) {
            return "auth";
        }
        if (status == 429) {
            return "rate_limit";
        }
        if (status >= 500) {
            return "upstream_5xx";
        }
        if (status >= 400) {
            return "upstream_4xx";
        }
        return "unknown";
    }

    private static String firstServerUrl(JsonNode node) {
        JsonNode servers = node.path("servers");
        if (!servers.isArray() || servers.isEmpty()) {
            return null;
        }
        return text(servers.get(0), "url");
    }

    private static String firstPathServerUrl(JsonNode paths) {
        if (!paths.isObject()) {
            return null;
        }
        Iterator<Map.Entry<String, JsonNode>> pathFields = paths.fields();
        while (pathFields.hasNext()) {
            JsonNode pathItem = pathFields.next().getValue();
            String url = firstServerUrl(pathItem);
            if (url != null && !url.isBlank()) {
                return url;
            }
            if (pathItem == null || !pathItem.isObject()) {
                continue;
            }
            for (String method : HTTP_METHODS) {
                url = firstServerUrl(pathItem.path(method));
                if (url != null && !url.isBlank()) {
                    return url;
                }
            }
        }
        return null;
    }

    private static String firstNonBlank(String first, String second) {
        if (first != null && !first.isBlank()) {
            return first;
        }
        if (second != null && !second.isBlank()) {
            return second;
        }
        return null;
    }

    private static String stripTrailingSlash(String url) {
        if (url.endsWith("/")) {
            return url.substring(0, url.length() - 1);
        }
        return url;
    }

    private static void putNullableText(ObjectNode node, String field, String value) {
        if (value == null || value.isBlank()) {
            node.putNull(field);
        } else {
            node.put(field, value.trim());
        }
    }

    private static String scalar(JsonNode parent, String field) {
        if (parent == null || !parent.isObject()) {
            return null;
        }
        JsonNode node = parent.get(field);
        if (node == null || node.isNull() || !node.isValueNode()) {
            return null;
        }
        String value = node.asText();
        return value == null || value.isBlank() ? null : value;
    }

    private static String text(JsonNode parent, String field) {
        if (parent == null || !parent.isObject()) {
            return null;
        }
        JsonNode node = parent.get(field);
        if (node == null || node.isNull() || !node.isValueNode()) {
            return null;
        }
        return node.asText();
    }

    private static ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
