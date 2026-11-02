package com.diploma.platform.events;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;

public record EventEnvelope(
        @JsonProperty("event_id")
        String eventId,
        EventType type,
        @JsonProperty("connector_id")
        String connectorId,
        @JsonProperty("execution_id")
        String executionId,
        @JsonProperty("version_id")
        String versionId,
        PipelineStageName stage,
        Instant ts,
        JsonNode payload
) {
}
