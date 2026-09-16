package com.diploma.platform.analytics.api;

import java.time.Instant;

import com.fasterxml.jackson.databind.JsonNode;

public record MetricResponse(
        String eventId,
        String type,
        String connectorId,
        String executionId,
        String stage,
        Instant ts,
        JsonNode payload
) {
}
