package com.diploma.platform.research.pipeline;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
public class ManifestCritic {

    private static final String API_VERSION = "connector.diploma/v1";
    private static final String KIND = "Connector";
    private static final Set<String> AUTH_TYPES = Set.of("none", "apiKey", "bearer", "basic");
    private static final Pattern ID_PATTERN = Pattern.compile("^[a-z0-9]+(?:-[a-z0-9]+)*$");
    private static final Pattern DURATION = Pattern.compile("^[1-9]\\d*[smh]$");
    private static final Pattern PLACEHOLDER = Pattern.compile("^\\{\\{(params|secrets)\\.[A-Za-z0-9_.-]+}}$");
    private static final Pattern LOOKS_LIKE_SECRET = Pattern.compile("^[A-Za-z0-9_-]{24,}$");

    private final ObjectMapper yamlMapper = new ObjectMapper(new YAMLFactory());

    public List<String> critique(String manifestYaml) {
        JsonNode root;
        try {
            root = yamlMapper.readTree(manifestYaml);
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "manifestYaml is not valid YAML");
        }
        List<String> problems = new ArrayList<>();
        validate(root, problems);
        if (!problems.isEmpty()) {
            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "Manifest critic rejected draft: " + String.join("; ", problems));
        }
        return List.of();
    }

    private void validate(JsonNode root, List<String> problems) {
        if (root == null || !root.isObject()) {
            problems.add("Manifest must be an object");
            return;
        }
        if (!API_VERSION.equals(text(root, "apiVersion"))) {
            problems.add("apiVersion must be " + API_VERSION);
        }
        if (!KIND.equals(text(root, "kind"))) {
            problems.add("kind must be Connector");
        }

        JsonNode metadata = root.get("metadata");
        if (metadata == null || !metadata.isObject()) {
            problems.add("metadata object is required");
            return;
        }
        String id = text(metadata, "id");
        if (id == null || !ID_PATTERN.matcher(id).matches()) {
            problems.add("metadata.id must be lowercase kebab-case");
        }
        if (blank(text(metadata, "name"))) {
            problems.add("metadata.name is required");
        }
        if (blank(text(metadata, "version"))) {
            problems.add("metadata.version is required");
        }

        JsonNode spec = root.get("spec");
        if (spec == null || !spec.isObject()) {
            problems.add("spec object is required");
            return;
        }
        String transport = text(spec, "transport");
        if (!"http".equals(transport) && !"websocket".equals(transport)) {
            problems.add("spec.transport must be http or websocket");
        }

        JsonNode source = spec.get("source");
        if (source == null || !source.isObject()) {
            problems.add("spec.source is required");
            return;
        }
        String url = text(source, "url");
        if ("websocket".equals(transport)) {
            if (blank(url) || !(url.startsWith("wss://") || url.startsWith("ws://"))) {
                problems.add("spec.source.url must be absolute ws(s)");
            }
            if (!source.path("subscribe").isObject()) {
                problems.add("spec.source.subscribe object is required for websocket");
            }
        } else {
            if (blank(text(source, "method"))) {
                problems.add("spec.source.method is required");
            }
            if (blank(url) || !(url.startsWith("https://") || url.startsWith("http://"))) {
                problems.add("spec.source.url must be absolute http(s)");
            }
        }

        JsonNode auth = spec.get("auth");
        if (auth == null || !auth.isObject()) {
            problems.add("spec.auth is required");
            return;
        }
        String authType = text(auth, "type");
        if (authType == null || !AUTH_TYPES.contains(authType)) {
            problems.add("spec.auth.type is invalid");
        } else if (!"none".equals(authType)) {
            if (blank(text(auth, "secretRef"))) {
                problems.add("spec.auth.secretRef is required");
            }
            if ("apiKey".equals(authType)) {
                String in = text(auth, "in");
                if (in == null || !Set.of("query", "header", "cookie").contains(in)) {
                    problems.add("spec.auth.in must be query|header|cookie");
                }
                if (blank(text(auth, "name"))) {
                    problems.add("spec.auth.name is required for apiKey");
                }
            }
        }

        if ("websocket".equals(transport)) {
            if (spec.has("polling") && !spec.get("polling").isNull()) {
                problems.add("spec.polling must be omitted for websocket");
            }
        } else {
            JsonNode polling = spec.get("polling");
            if (polling == null || !polling.isObject()) {
                problems.add("spec.polling is required");
            } else {
                String interval = text(polling, "interval");
                if (interval == null || !DURATION.matcher(interval).matches()) {
                    problems.add("spec.polling.interval is invalid");
                }
            }
        }

        JsonNode output = spec.get("output");
        if (output == null || !output.isObject() || blank(text(output, "topic"))) {
            problems.add("spec.output.topic is required");
        }

        rejectPlaintextSecrets(source.path("query"), problems);
        rejectPlaintextSecrets(source.path("headers"), problems);
    }

    private void rejectPlaintextSecrets(JsonNode mapNode, List<String> problems) {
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
                problems.add("Refuse plaintext secret-like value in " + entry.getKey());
            }
        }
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private static String text(JsonNode parent, String field) {
        JsonNode node = parent.get(field);
        if (node == null || node.isNull() || !node.isValueNode()) {
            return null;
        }
        String value = node.asText(null);
        return value == null ? null : value.trim();
    }
}
