package com.diploma.platform.research.pipeline;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import com.fasterxml.jackson.dataformat.yaml.YAMLGenerator;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * Deterministic ApiModel + selected operation → Connector Manifest v1 YAML.
 */
@Component
public class ManifestComposer {

    private static final Pattern EVERY_SECONDS = Pattern.compile(
            "every\\s+(\\d+)\\s*(seconds?|secs?|s)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern EVERY_MINUTES = Pattern.compile(
            "every\\s+(\\d+)\\s*(minutes?|mins?|m)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern EVERY_SECONDS_RU = Pattern.compile(
            "(?:кажд(?:ые|ую|ый)|раз\\s+в)\\s+(\\d+)\\s*секунд", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern EVERY_MINUTES_RU = Pattern.compile(
            "(?:кажд(?:ые|ую|ый)|раз\\s+в)\\s+(\\d+)\\s*минут", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private final ObjectMapper yamlMapper = new ObjectMapper(new YAMLFactory()
            .disable(YAMLGenerator.Feature.WRITE_DOC_START_MARKER)
            .enable(YAMLGenerator.Feature.MINIMIZE_QUOTES));

    public String compose(
            JsonNode apiModel,
            JsonNode operation,
            String userIntent,
            Map<String, String> paramsHints,
            Map<String, String> credentialsHints) {
        Map<String, String> params = paramsHints == null ? Map.of() : paramsHints;
        Map<String, String> credentials = credentialsHints == null ? Map.of() : credentialsHints;

        String operationUrl = text(operation, "url");
        if (operationUrl != null && (operationUrl.startsWith("wss://") || operationUrl.startsWith("ws://"))) {
            return composeWebsocket(apiModel, operation, operationUrl, credentials);
        }

        String baseUrl = text(operation, "serverUrl");
        if (baseUrl == null || baseUrl.isBlank()) {
            baseUrl = text(apiModel.path("api"), "baseUrl");
        }
        String path = text(operation, "path");
        if (baseUrl == null || path == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "baseUrl and operation.path are required");
        }

        String title = text(apiModel.path("api"), "title");
        String displayName = title == null
                ? text(operation, "id")
                : title.replace(" (hand fixture)", "").trim();
        displayName = shortenName(displayName);
        String id = slug(displayName == null ? text(operation, "id") : displayName);

        ObjectNode root = yamlMapper.createObjectNode();
        root.put("apiVersion", "connector.diploma/v1");
        root.put("kind", "Connector");

        ObjectNode metadata = root.putObject("metadata");
        metadata.put("id", id);
        metadata.put("name", displayName);
        metadata.put("version", "1");
        ObjectNode labels = metadata.putObject("labels");
        labels.put("transport", "http");
        labels.put("source", id.contains("openweather") ? "openweathermap" : id);

        ObjectNode spec = root.putObject("spec");
        spec.put("transport", "http");

        ObjectNode source = spec.putObject("source");
        source.put("method", text(operation, "method"));
        source.put("url", runtimePath(joinUrl(baseUrl, path)));

        AuthSelection auth = selectAuth(apiModel, operation, credentials);
        ObjectNode query = source.putObject("query");
        buildQuery(query, operation, auth, params, userIntent);
        buildBody(source, operation, params);

        ObjectNode authNode = spec.putObject("auth");
        authNode.put("type", auth.type());
        if (!"none".equals(auth.type())) {
            authNode.put("in", auth.in());
            authNode.put("name", auth.name());
            authNode.put("secretRef", auth.secretRef());
        }

        ObjectNode polling = spec.putObject("polling");
        polling.put("interval", parseInterval(userIntent));
        polling.put("timeout", "10s");

        ObjectNode output = spec.putObject("output");
        output.put("topic", "connectors." + id.replace('-', '.'));

        ObjectNode map = spec.putObject("map");
        map.put("eventType", eventType(id));
        ObjectNode fields = map.putObject("fields");
        mapResponseFields(fields, operation.path("responseSchema"), query);

        try {
            return yamlMapper.writeValueAsString(root);
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Failed to serialize manifest YAML");
        }
    }

    private String composeWebsocket(
            JsonNode apiModel,
            JsonNode operation,
            String url,
            Map<String, String> credentials) {
        String title = text(apiModel.path("api"), "title");
        String displayName = title == null ? text(operation, "id") : title.replace(" (hand fixture)", "").trim();
        displayName = shortenName(displayName);
        String id = slug(displayName == null ? text(operation, "id") : displayName);

        ObjectNode root = yamlMapper.createObjectNode();
        root.put("apiVersion", "connector.diploma/v1");
        root.put("kind", "Connector");
        ObjectNode metadata = root.putObject("metadata");
        metadata.put("id", id);
        metadata.put("name", displayName);
        metadata.put("version", "1");
        ObjectNode labels = metadata.putObject("labels");
        labels.put("transport", "websocket");
        labels.put("source", id);

        ObjectNode spec = root.putObject("spec");
        spec.put("transport", "websocket");
        ObjectNode source = spec.putObject("source");
        source.put("url", url);
        source.putObject("subscribe");

        AuthSelection auth = selectAuth(apiModel, operation, credentials);
        ObjectNode authNode = spec.putObject("auth");
        authNode.put("type", auth.type());
        if (!"none".equals(auth.type())) {
            authNode.put("in", auth.in());
            authNode.put("name", auth.name());
            authNode.put("secretRef", auth.secretRef());
        }

        ObjectNode output = spec.putObject("output");
        output.put("topic", "connectors." + id.replace('-', '.'));
        ObjectNode map = spec.putObject("map");
        map.put("eventType", eventType(id));
        ObjectNode fields = map.putObject("fields");
        mapResponseFields(fields, operation.path("responseSchema"), null);

        try {
            return yamlMapper.writeValueAsString(root);
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Failed to serialize manifest YAML");
        }
    }

    private void buildQuery(
            ObjectNode query,
            JsonNode operation,
            AuthSelection auth,
            Map<String, String> params,
            String userIntent) {
        JsonNode parameters = operation.path("parameters");
        if (!parameters.isArray()) {
            return;
        }
        for (JsonNode parameter : parameters) {
            if (!"query".equals(text(parameter, "in"))) {
                continue;
            }
            String name = text(parameter, "name");
            if (name == null) {
                continue;
            }
            if (auth.paramName() != null && auth.paramName().equals(name) && "query".equals(auth.in())) {
                query.put(name, "{{secrets." + auth.secretRef() + "}}");
                continue;
            }
            if ("q".equals(name) && params.containsKey("city")) {
                query.put(name, "{{params.city}}");
                continue;
            }
            if (params.containsKey(name)) {
                query.put(name, params.get(name));
                continue;
            }
            if ("units".equals(name) && userIntent != null && userIntent.toLowerCase(Locale.ROOT).contains("metric")) {
                query.put(name, "metric");
                continue;
            }
            if (parameter.path("required").asBoolean(false)) {
                query.put(name, "{{params." + name + "}}");
            }
        }
    }

    private void buildBody(ObjectNode source, JsonNode operation, Map<String, String> params) {
        String method = text(operation, "method");
        if (method == null) {
            return;
        }
        String normalized = method.toUpperCase(Locale.ROOT);
        if (!normalized.equals("POST") && !normalized.equals("PUT") && !normalized.equals("PATCH")) {
            return;
        }
        ObjectNode body = null;
        JsonNode parameters = operation.path("parameters");
        if (parameters.isArray()) {
            for (JsonNode parameter : parameters) {
                if (!"body".equals(text(parameter, "in"))) {
                    continue;
                }
                String name = text(parameter, "name");
                if (name == null) {
                    continue;
                }
                if (body == null) {
                    body = source.putObject("body");
                }
                body.put(name, params.containsKey(name) ? params.get(name) : "{{params." + name + "}}");
            }
        }
        JsonNode properties = operation.path("requestBody").path("schema").path("properties");
        if (properties.isObject()) {
            var fields = properties.fields();
            while (fields.hasNext()) {
                String name = fields.next().getKey();
                if (name == null || name.isBlank()) {
                    continue;
                }
                if (body == null) {
                    body = source.putObject("body");
                }
                if (!body.has(name)) {
                    body.put(name, params.containsKey(name) ? params.get(name) : "{{params." + name + "}}");
                }
            }
        }
        if (body != null && !body.isEmpty()) {
            ObjectNode headers = source.has("headers") && source.get("headers").isObject()
                    ? (ObjectNode) source.get("headers")
                    : source.putObject("headers");
            if (!headers.has("content-type")) {
                headers.put("content-type", "application/json");
            }
        }
    }

    private AuthSelection selectAuth(JsonNode apiModel, JsonNode operation, Map<String, String> credentials) {
        JsonNode authRefs = operation.path("auth");
        JsonNode schemes = apiModel.path("authSchemes");
        if (!authRefs.isArray() || authRefs.isEmpty() || !schemes.isArray()) {
            return AuthSelection.none();
        }
        String schemeId = authRefs.get(0).asText();
        for (JsonNode scheme : schemes) {
            if (!schemeId.equals(text(scheme, "id"))) {
                continue;
            }
            String type = text(scheme, "type");
            if (type == null || "none".equals(type) || "unknown".equals(type) || "oauth2".equals(type)) {
                return AuthSelection.none();
            }
            String secretRef = credentials.getOrDefault(
                    "secretRef",
                    nullTo(text(scheme, "secretRefHint"), schemeId.toUpperCase(Locale.ROOT) + "_API_KEY"));
            return new AuthSelection(
                    type,
                    text(scheme, "in"),
                    text(scheme, "name"),
                    secretRef,
                    text(scheme, "name"));
        }
        return AuthSelection.none();
    }

    private void mapResponseFields(ObjectNode fields, JsonNode schema, JsonNode query) {
        List<String> sections = selectedSections(query);
        if (sections.isEmpty()) {
            flattenSchemaFields(fields, schema, "$");
            return;
        }
        mapRootScalars(fields, schema);
        for (String section : sections) {
            mapSelectedSection(fields, schema, section, query.path(section).asText(""));
        }
    }

    private static List<String> selectedSections(JsonNode query) {
        List<String> sections = new ArrayList<>();
        if (query == null || !query.isObject()) {
            return sections;
        }
        for (String section : List.of("current", "minutely_15", "hourly", "daily")) {
            if (!query.path(section).asText("").isBlank()) {
                sections.add(section);
            }
        }
        return sections;
    }

    private void mapRootScalars(ObjectNode fields, JsonNode schema) {
        JsonNode properties = schema == null ? null : schema.path("properties");
        if (properties == null || !properties.isObject()) {
            return;
        }
        Iterator<Map.Entry<String, JsonNode>> it = properties.fields();
        while (it.hasNext()) {
            Map.Entry<String, JsonNode> entry = it.next();
            JsonNode child = entry.getValue();
            String childType = text(child, "type");
            if ("object".equals(childType) || child.has("properties") || "array".equals(childType)) {
                continue;
            }
            putField(fields, entry.getKey(), "$." + entry.getKey());
        }
    }

    private void mapSelectedSection(ObjectNode fields, JsonNode schema, String section, String requested) {
        JsonNode sectionProperties = schema == null
                ? null
                : schema.path("properties").path(section).path("properties");
        for (String variable : requested.split(",")) {
            String name = variable.trim();
            if (name.isEmpty()) {
                continue;
            }
            putField(fields, name, "$." + section + "." + name);
        }
        if (sectionProperties != null && sectionProperties.isObject()) {
            if (sectionProperties.has("time")) {
                putField(fields, "time", "$." + section + ".time");
            }
            if ("current".equals(section) && sectionProperties.has("interval")) {
                putField(fields, "interval", "$.current.interval");
            }
        }
    }

    private void flattenSchemaFields(ObjectNode fields, JsonNode schema, String jsonPath) {
        if (schema == null || schema.isMissingNode() || schema.isNull()) {
            return;
        }
        String type = text(schema, "type");
        if ("object".equals(type) || schema.has("properties")) {
            JsonNode properties = schema.path("properties");
            if (!properties.isObject()) {
                return;
            }
            Iterator<Map.Entry<String, JsonNode>> it = properties.fields();
            while (it.hasNext()) {
                Map.Entry<String, JsonNode> entry = it.next();
                String nextPath = jsonPath + "." + entry.getKey();
                JsonNode child = entry.getValue();
                String childType = text(child, "type");
                if ("object".equals(childType) || child.has("properties")) {
                    flattenSchemaFields(fields, child, nextPath);
                } else if ("array".equals(childType)) {
                    JsonNode items = child.path("items");
                    if (items.has("properties") || "object".equals(text(items, "type"))) {
                        flattenSchemaFields(fields, items, nextPath + "[*]");
                    } else {
                        putField(fields, entry.getKey(), nextPath);
                    }
                } else {
                    putField(fields, fieldAlias(entry.getKey(), nextPath), nextPath);
                }
            }
            return;
        }
        putField(fields, "value", jsonPath);
    }

    private static void putField(ObjectNode fields, String name, String jsonPath) {
        if (!fields.has(name)) {
            fields.put(name, jsonPath);
        }
    }

    private static String fieldAlias(String propertyName, String jsonPath) {
        if ("name".equals(propertyName) && jsonPath.endsWith(".name")) {
            return "city";
        }
        if ("main".equals(propertyName) && jsonPath.contains("weather")) {
            return "condition";
        }
        if ("description".equals(propertyName) && jsonPath.contains("weather")) {
            return "description";
        }
        if ("speed".equals(propertyName) && jsonPath.contains("wind")) {
            return "windSpeed";
        }
        if ("dt".equals(propertyName)) {
            return "observedAt";
        }
        if ("temp".equals(propertyName)) {
            return "temp";
        }
        if ("humidity".equals(propertyName)) {
            return "humidity";
        }
        if ("pressure".equals(propertyName)) {
            return "pressure";
        }
        if ("lat".equals(propertyName)) {
            return "lat";
        }
        if ("lon".equals(propertyName)) {
            return "lon";
        }
        return propertyName;
    }

    static String parseInterval(String userIntent) {
        if (userIntent == null || userIntent.isBlank()) {
            return "60s";
        }
        Matcher minutes = EVERY_MINUTES.matcher(userIntent);
        if (minutes.find()) {
            return minutes.group(1) + "m";
        }
        Matcher minutesRu = EVERY_MINUTES_RU.matcher(userIntent);
        if (minutesRu.find()) {
            return minutesRu.group(1) + "m";
        }
        Matcher seconds = EVERY_SECONDS.matcher(userIntent);
        if (seconds.find()) {
            return seconds.group(1) + "s";
        }
        Matcher secondsRu = EVERY_SECONDS_RU.matcher(userIntent);
        if (secondsRu.find()) {
            return secondsRu.group(1) + "s";
        }
        return "60s";
    }

    private static String runtimePath(String url) {
        return url.replaceAll("\\{([A-Za-z_][A-Za-z0-9_]*)}", "{{params.$1}}");
    }

    private static String joinUrl(String baseUrl, String path) {
        String base = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        if (!path.startsWith("/")) {
            return base + "/" + path;
        }
        return base + path;
    }

    private static String slug(String value) {
        String cleaned = value.toLowerCase(Locale.ROOT)
                .replaceAll("\\(.*?\\)", " ")
                .replaceAll("[^a-z0-9]+", "-")
                .replaceAll("^-+|-+$", "");
        if (cleaned.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Cannot derive metadata.id from title");
        }
        if (cleaned.length() > 48) {
            cleaned = cleaned.substring(0, 48).replaceAll("-+$", "");
        }
        return cleaned;
    }

    private static String shortenName(String name) {
        return name.replace(" Weather", "").trim();
    }

    private static String eventType(String id) {
        if (id.contains("weather")) {
            return "WEATHER_SNAPSHOT";
        }
        return id.replace('-', '_').toUpperCase(Locale.ROOT);
    }

    private static String text(JsonNode node, String field) {
        if (node == null || node.isMissingNode()) {
            return null;
        }
        JsonNode value = node.get(field);
        if (value == null || value.isNull() || !value.isValueNode()) {
            return null;
        }
        String text = value.asText();
        return text == null || text.isBlank() ? null : text.trim();
    }

    private static String nullTo(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    private record AuthSelection(String type, String in, String name, String secretRef, String paramName) {
        static AuthSelection none() {
            return new AuthSelection("none", null, null, null, null);
        }
    }
}
