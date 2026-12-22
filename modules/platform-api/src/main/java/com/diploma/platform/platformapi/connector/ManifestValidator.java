package com.diploma.platform.platformapi.connector;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import com.fasterxml.jackson.databind.JsonNode;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * Validates Connector Manifest v1 and legacy flat JSON manifests used by current tests/UI.
 */
@Component
class ManifestValidator {

    static final String API_VERSION = "connector.diploma/v1";
    static final String KIND = "Connector";

    private static final Set<String> TRANSPORTS_V1 = Set.of("http", "websocket", "webhook");
    private static final Set<String> TRANSPORTS_LEGACY = Set.of("http", "websocket", "webhook");
    private static final Set<String> AUTH_TYPES = Set.of("none", "apiKey", "bearer", "basic");
    private static final Pattern ID_PATTERN = Pattern.compile("^[a-z0-9]+(?:-[a-z0-9]+)*$");
    private static final Pattern DURATION = Pattern.compile("^[1-9]\\d*[smh]$");
    private static final Pattern PLACEHOLDER = Pattern.compile("^\\{\\{(params|secrets)\\.[A-Za-z0-9_.-]+}}$");
    private static final Pattern LOOKS_LIKE_SECRET = Pattern.compile("^[A-Za-z0-9_-]{24,}$");

    void validate(JsonNode manifest) {
        if (manifest == null || !manifest.isObject()) {
            throw badRequest("Manifest is required");
        }

        if (manifest.hasNonNull("apiVersion") || manifest.hasNonNull("kind") || manifest.has("spec")) {
            validateV1(manifest);
            return;
        }
        validateLegacy(manifest);
    }

    private void validateV1(JsonNode root) {
        if (!API_VERSION.equals(text(root, "apiVersion"))) {
            throw badRequest("apiVersion must be " + API_VERSION);
        }
        if (!KIND.equals(text(root, "kind"))) {
            throw badRequest("kind must be Connector");
        }

        JsonNode metadata = object(root, "metadata");
        String id = text(metadata, "id");
        if (id == null || !ID_PATTERN.matcher(id).matches()) {
            throw badRequest("metadata.id must be lowercase kebab-case");
        }
        requireNonBlank(metadata, "name", "metadata.name is required");
        requireNonBlank(metadata, "version", "metadata.version is required");

        JsonNode spec = object(root, "spec");
        String transport = text(spec, "transport");
        if (transport == null || !TRANSPORTS_V1.contains(transport)) {
            throw badRequest("Unsupported spec.transport");
        }

        JsonNode source = object(spec, "source");
        validateSource(transport, source);

        JsonNode auth = object(spec, "auth");
        String authType = text(auth, "type");
        if (authType == null || !AUTH_TYPES.contains(authType)) {
            throw badRequest("spec.auth.type is required");
        }
        if (!"none".equals(authType)) {
            requireNonBlank(auth, "secretRef", "spec.auth.secretRef is required when auth.type is not none");
            if ("apiKey".equals(authType)) {
                String in = text(auth, "in");
                if (in == null || !Set.of("query", "header", "cookie").contains(in)) {
                    throw badRequest("spec.auth.in must be query|header|cookie for apiKey");
                }
                requireNonBlank(auth, "name", "spec.auth.name is required for apiKey");
            }
        }

        if ("http".equals(transport)) {
            JsonNode polling = object(spec, "polling");
            String interval = text(polling, "interval");
            if (interval == null || !DURATION.matcher(interval).matches()) {
                throw badRequest("spec.polling.interval is required (e.g. 60s, 5m)");
            }
        }
        if ("websocket".equals(transport) && spec.has("polling") && !spec.get("polling").isNull()) {
            throw badRequest("spec.polling must be omitted for websocket");
        }

        JsonNode output = object(spec, "output");
        requireNonBlank(output, "topic", "spec.output.topic is required");

        rejectPlaintextSecrets(source.path("query"));
        rejectPlaintextSecrets(source.path("headers"));
    }

    private void validateLegacy(JsonNode manifest) {
        String transport = text(manifest, "transport");
        String normalized = transport == null ? null : transport.toLowerCase(Locale.ROOT);
        if (normalized == null || !TRANSPORTS_LEGACY.contains(normalized)) {
            throw badRequest("Unsupported manifest transport");
        }
    }

    private void validateSource(String transport, JsonNode source) {
        if ("http".equals(transport)) {
            requireNonBlank(source, "method", "spec.source.method is required");
            String url = text(source, "url");
            if (url == null || url.isBlank()) {
                throw badRequest("spec.source.url is required");
            }
            if (!(url.startsWith("https://") || url.startsWith("http://"))) {
                throw badRequest("spec.source.url must be absolute http(s) URL");
            }
            return;
        }
        if ("websocket".equals(transport)) {
            String url = text(source, "url");
            if (url == null || !(url.startsWith("wss://") || url.startsWith("ws://"))) {
                throw badRequest("spec.source.url must be absolute ws(s) URL");
            }
            if (!source.path("subscribe").isObject()) {
                throw badRequest("spec.source.subscribe object is required for websocket");
            }
            return;
        }
        String path = text(source, "path");
        if (path != null && !path.startsWith("/")) {
            throw badRequest("spec.source.path must start with /");
        }
    }

    private void rejectPlaintextSecrets(JsonNode mapNode) {
        if (mapNode == null || !mapNode.isObject()) {
            return;
        }
        Iterator<Map.Entry<String, JsonNode>> fields = mapNode.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> entry = fields.next();
            if (!entry.getValue().isTextual()) {
                continue;
            }
            String value = entry.getValue().asText();
            if (PLACEHOLDER.matcher(value).matches()) {
                continue;
            }
            if (LOOKS_LIKE_SECRET.matcher(value).matches()) {
                throw badRequest("Refuse plaintext secret-like value in " + entry.getKey()
                        + "; use {{secrets.REF}} placeholder");
            }
        }
    }

    private static JsonNode object(JsonNode parent, String field) {
        JsonNode node = parent.get(field);
        if (node == null || !node.isObject()) {
            throw badRequest(field + " object is required");
        }
        return node;
    }

    private static void requireNonBlank(JsonNode parent, String field, String message) {
        String value = text(parent, field);
        if (value == null || value.isBlank()) {
            throw badRequest(message);
        }
    }

    private static String text(JsonNode parent, String field) {
        JsonNode node = parent.get(field);
        if (node == null || node.isNull()) {
            return null;
        }
        String value = node.asText(null);
        return value == null ? null : value.trim();
    }

    private static ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    /** Exposed for unit tests without Spring. */
    static List<String> supportedTransportsV1() {
        return new ArrayList<>(TRANSPORTS_V1);
    }
}
