package com.diploma.platform.platformapi.pipeline;

import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class PipelineLogWriter {

    private static final Logger log = LoggerFactory.getLogger(PipelineLogWriter.class);
    private static final String REDACTED = "***";
    private static final Set<String> SECRET_KEYS = Set.of(
            "password",
            "passwd",
            "secret",
            "token",
            "access_token",
            "refresh_token",
            "authorization",
            "api_key",
            "apikey",
            "api-key",
            "access_key",
            "secret_key",
            "secretkey",
            "credential",
            "credentials",
            "private_key",
            "client_secret");

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    PipelineLogWriter(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    public void persist(UUID executionId, String eventName, Object data) {
        if (executionId == null || eventName == null) {
            return;
        }
        if (!"log.append".equals(eventName) && !"stage.updated".equals(eventName)) {
            return;
        }
        try {
            UUID connectorId = lookupConnectorId(executionId);
            if (connectorId == null) {
                return;
            }
            JsonNode tree = data == null ? objectMapper.createObjectNode() : objectMapper.valueToTree(data);
            JsonNode sanitized = redact(tree);
            String stage = truncate(stageOf(eventName, sanitized), 32);
            String level = truncate(levelOf(eventName, sanitized), 16);
            String message = messageOf(eventName, sanitized);
            String payloadJson = sanitized == null || sanitized.isNull() || sanitized.isMissingNode()
                    ? null
                    : objectMapper.writeValueAsString(sanitized);
            jdbcTemplate.update(
                    """
                            INSERT INTO pipeline_logs (execution_id, connector_id, stage, level, message, payload_json)
                            VALUES (?, ?, ?, ?, ?, ?::jsonb)
                            """,
                    executionId,
                    connectorId,
                    stage,
                    level,
                    message,
                    payloadJson);
        } catch (RuntimeException | com.fasterxml.jackson.core.JsonProcessingException e) {
            log.warn("Failed to persist pipeline log for execution {}: {}", executionId, e.toString());
        }
    }

    private UUID lookupConnectorId(UUID executionId) {
        List<UUID> rows = jdbcTemplate.query(
                "SELECT connector_id FROM pipeline_executions WHERE id = ?",
                (rs, rowNum) -> UUID.fromString(rs.getString("connector_id")),
                executionId);
        return rows.stream().findFirst().orElse(null);
    }

    private static String stageOf(String eventName, JsonNode data) {
        if (data == null || data.isNull() || data.isMissingNode()) {
            return null;
        }
        if ("stage.updated".equals(eventName)) {
            return textOrNull(data, "name");
        }
        return textOrNull(data, "stage");
    }

    private static String levelOf(String eventName, JsonNode data) {
        JsonNode payload = payloadOf(eventName, data);
        String explicit = firstText(payload, "level", "severity");
        if (explicit != null) {
            return explicit.toUpperCase(Locale.ROOT);
        }
        if ("stage.updated".equals(eventName)) {
            String status = textOrNull(data, "status");
            if (status != null && "FAILED".equalsIgnoreCase(status)) {
                return "ERROR";
            }
        }
        if (payload != null) {
            String status = textOrNull(payload, "status");
            if (status != null && ("failed".equalsIgnoreCase(status) || "error".equalsIgnoreCase(status))) {
                return "ERROR";
            }
        }
        return "INFO";
    }

    private String messageOf(String eventName, JsonNode data) {
        if ("stage.updated".equals(eventName)) {
            String name = textOrNull(data, "name");
            String status = textOrNull(data, "status");
            if (name != null && status != null) {
                String error = textOrNull(data, "errorSummary");
                if (error != null && "FAILED".equalsIgnoreCase(status)) {
                    return error;
                }
                return "Stage " + name + " " + status;
            }
            return "stage.updated";
        }
        JsonNode payload = payloadOf(eventName, data);
        String message = firstText(payload, "message", "line", "log", "status", "eventType", "name", "error");
        if (message != null && !message.isBlank()) {
            return message;
        }
        String stage = textOrNull(data, "stage");
        return stage == null ? "log.append" : "log.append " + stage;
    }

    private static JsonNode payloadOf(String eventName, JsonNode data) {
        if (data == null) {
            return null;
        }
        if ("log.append".equals(eventName) && data.has("payload")) {
            return data.get("payload");
        }
        return data;
    }

    private JsonNode redact(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return node;
        }
        if (node.isObject()) {
            ObjectNode copy = objectMapper.createObjectNode();
            Iterator<String> names = node.fieldNames();
            while (names.hasNext()) {
                String name = names.next();
                if (isSecretKey(name)) {
                    copy.put(name, REDACTED);
                } else {
                    copy.set(name, redact(node.get(name)));
                }
            }
            return copy;
        }
        if (node.isArray()) {
            ArrayNode copy = objectMapper.createArrayNode();
            for (JsonNode child : node) {
                copy.add(redact(child));
            }
            return copy;
        }
        return node;
    }

    private static boolean isSecretKey(String name) {
        if (name == null) {
            return false;
        }
        String normalized = name.toLowerCase(Locale.ROOT).replace('-', '_');
        if (SECRET_KEYS.contains(normalized) || SECRET_KEYS.contains(name.toLowerCase(Locale.ROOT))) {
            return true;
        }
        return normalized.contains("password")
                || normalized.contains("secret")
                || normalized.endsWith("_token")
                || normalized.endsWith("apikey")
                || normalized.contains("api_key");
    }

    private static String firstText(JsonNode node, String... fields) {
        if (node == null || !node.isObject()) {
            if (node != null && node.isTextual() && !node.asText().isBlank()) {
                return node.asText();
            }
            return null;
        }
        for (String field : fields) {
            String value = textOrNull(node, field);
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return null;
    }

    private static String textOrNull(JsonNode node, String field) {
        if (node == null || !node.has(field) || node.get(field).isNull() || node.get(field).isMissingNode()) {
            return null;
        }
        JsonNode value = node.get(field);
        if (value.isValueNode()) {
            String text = value.asText();
            return text == null || text.isBlank() ? null : text;
        }
        return null;
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }
}
