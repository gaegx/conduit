package com.diploma.platform.platformapi.pipeline;

import java.time.Instant;

import com.fasterxml.jackson.databind.JsonNode;

public record PipelineLogResponse(
        long id,
        String stage,
        String level,
        String message,
        Instant createdAt,
        JsonNode payload) {
}
