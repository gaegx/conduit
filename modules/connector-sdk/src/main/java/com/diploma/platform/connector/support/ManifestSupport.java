package com.diploma.platform.connector.support;

import java.time.Duration;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.diploma.platform.connector.ConnectorContext;
import com.diploma.platform.connector.ConnectorErrorClass;
import com.diploma.platform.connector.ConnectorException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Shared manifest placeholder, duration, and JSONPath helpers for transport runners.
 */
public final class ManifestSupport {

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{(params|secrets)\\.([A-Za-z0-9_.-]+)}}");

    private ManifestSupport() {
    }

    public static Duration parseDuration(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("duration is required");
        }
        String value = raw.trim();
        char unit = value.charAt(value.length() - 1);
        long amount = Long.parseLong(value.substring(0, value.length() - 1));
        return switch (unit) {
            case 's' -> Duration.ofSeconds(amount);
            case 'm' -> Duration.ofMinutes(amount);
            case 'h' -> Duration.ofHours(amount);
            default -> throw new IllegalArgumentException("Unsupported duration: " + raw);
        };
    }

    public static String resolvePlaceholders(ConnectorContext context, String template) throws ConnectorException {
        if (template == null) {
            return "";
        }
        Matcher matcher = PLACEHOLDER.matcher(template);
        StringBuilder out = new StringBuilder();
        while (matcher.find()) {
            String kind = matcher.group(1);
            String name = matcher.group(2);
            String replacement;
            if ("params".equals(kind)) {
                replacement = context.param(name).orElseThrow(() ->
                        new ConnectorException(ConnectorErrorClass.CONFIG, "Missing param: " + name));
            } else {
                replacement = context.secrets().get(name).orElseThrow(() ->
                        new ConnectorException(ConnectorErrorClass.CONFIG, "Missing secret: " + name));
            }
            matcher.appendReplacement(out, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    public static String resolveJsonTemplate(ConnectorContext context, ObjectMapper mapper, JsonNode node)
            throws ConnectorException {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return "";
        }
        if (node.isTextual()) {
            return resolvePlaceholders(context, node.asText());
        }
        try {
            return resolvePlaceholders(context, mapper.writeValueAsString(node));
        } catch (ConnectorException e) {
            throw e;
        } catch (Exception e) {
            throw new ConnectorException(ConnectorErrorClass.CONFIG, "Failed to render template", e);
        }
    }

    public static Optional<String> secret(ConnectorContext context, String ref) {
        if (ref == null || ref.isBlank()) {
            return Optional.empty();
        }
        return context.secrets().get(ref);
    }

    public static Map<String, Object> project(ObjectMapper mapper, JsonNode mapNode, JsonNode raw) {
        Map<String, Object> projected = new HashMap<>();
        JsonNode fields = mapNode == null ? null : mapNode.path("fields");
        if (fields == null || !fields.isObject()) {
            projected.put("raw", raw);
            return projected;
        }
        Iterator<Map.Entry<String, JsonNode>> it = fields.fields();
        while (it.hasNext()) {
            Map.Entry<String, JsonNode> field = it.next();
            JsonNode value = readJsonPath(raw, field.getValue().asText());
            if (value == null || value.isMissingNode() || value.isNull()) {
                continue;
            }
            projected.put(field.getKey(), mapper.convertValue(value, Object.class));
        }
        return projected;
    }

    public static JsonNode readJsonPath(JsonNode root, String path) {
        if (path == null || path.isBlank()) {
            return root;
        }
        String normalized = path.startsWith("$.") ? path.substring(2) : path.startsWith("$") ? path.substring(1) : path;
        if (normalized.startsWith(".")) {
            normalized = normalized.substring(1);
        }
        JsonNode current = root;
        if (normalized.isBlank()) {
            return current;
        }
        String[] parts = normalized.split("\\.");
        for (String part : parts) {
            if (current == null || current.isMissingNode()) {
                return current;
            }
            int bracket = part.indexOf('[');
            if (bracket < 0) {
                current = current.path(part);
                continue;
            }
            String name = part.substring(0, bracket);
            if (!name.isBlank()) {
                current = current.path(name);
            }
            while (bracket >= 0) {
                int end = part.indexOf(']', bracket);
                int index = Integer.parseInt(part.substring(bracket + 1, end));
                current = current.path(index);
                bracket = part.indexOf('[', end);
            }
        }
        return current;
    }
}
