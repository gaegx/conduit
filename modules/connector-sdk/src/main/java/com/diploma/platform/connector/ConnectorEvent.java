package com.diploma.platform.connector;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Domain event produced by a connector before bus serialization.
 */
public record ConnectorEvent(
        String eventType,
        Instant occurredAt,
        String topic,
        Map<String, Object> payload,
        JsonNode raw,
        Map<String, String> metadata
) {
    public ConnectorEvent {
        Objects.requireNonNull(eventType, "eventType");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(topic, "topic");
        payload = copyPresent(payload);
        metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
    }

    private static Map<String, Object> copyPresent(Map<String, Object> payload) {
        if (payload == null || payload.isEmpty()) {
            return Map.of();
        }
        Map<String, Object> present = new LinkedHashMap<>();
        payload.forEach((key, value) -> {
            if (key != null && value != null) {
                present.put(key, value);
            }
        });
        return Map.copyOf(present);
    }
}
