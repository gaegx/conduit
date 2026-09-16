package com.diploma.platform.analytics.ch;

import java.time.Instant;

public record TelemetryEventRow(
        String eventId,
        String type,
        String connectorId,
        String executionId,
        String stage,
        Instant ts,
        String payload
) {
}
