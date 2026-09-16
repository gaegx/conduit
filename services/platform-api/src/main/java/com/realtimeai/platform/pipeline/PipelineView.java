package com.realtimeai.platform.pipeline;

import java.time.Instant;
import java.util.List;

public record PipelineView(
        String executionId,
        String connectorId,
        String status,
        String currentStage,
        Instant createdAt,
        Instant finishedAt,
        List<StageView> stages
) {
}
