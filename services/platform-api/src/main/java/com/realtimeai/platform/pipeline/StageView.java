package com.realtimeai.platform.pipeline;

import java.time.Instant;

public record StageView(
        String name,
        String status,
        Instant startedAt,
        Instant finishedAt,
        Long durationMs,
        String errorSummary,
        String resultJson
) {
}
