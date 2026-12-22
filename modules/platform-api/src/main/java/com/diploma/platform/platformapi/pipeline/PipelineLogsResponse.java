package com.diploma.platform.platformapi.pipeline;

import java.util.List;
import java.util.UUID;

public record PipelineLogsResponse(UUID executionId, List<PipelineLogResponse> logs) {
}
