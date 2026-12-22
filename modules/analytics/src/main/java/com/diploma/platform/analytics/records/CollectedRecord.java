package com.diploma.platform.analytics.records;

import java.time.Instant;

public record CollectedRecord(
        Instant ts,
        String connectorId,
        String executionId,
        String stage,
        String eventType,
        String topic,
        String payload) {
}
