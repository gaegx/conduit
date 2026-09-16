package com.realtimeai.common.messaging;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Shared bus message. Commands, facts and telemetry use the same envelope
 * so Redis Streams can later be swapped for Kafka without changing the contract.
 */
public record EventEnvelope(
        String eventId,
        String type,
        String connectorId,
        String executionId,
        String versionId,
        String stage,
        Instant ts,
        Map<String, Object> payload
) {

    public static EventEnvelope of(
            String type,
            String connectorId,
            String executionId,
            String versionId,
            String stage,
            Map<String, Object> payload
    ) {
        return new EventEnvelope(
                UUID.randomUUID().toString(),
                type,
                connectorId,
                executionId,
                versionId,
                stage,
                Instant.now(),
                payload == null ? Map.of() : payload
        );
    }
}
