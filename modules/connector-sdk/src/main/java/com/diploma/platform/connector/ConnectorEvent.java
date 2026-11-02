package com.diploma.platform.connector;

import java.time.Instant;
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
        payload = payload == null ? Map.of() : Map.copyOf(payload);
        metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
    }
}
