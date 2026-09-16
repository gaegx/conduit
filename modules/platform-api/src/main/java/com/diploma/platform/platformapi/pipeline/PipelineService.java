package com.diploma.platform.platformapi.pipeline;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import com.diploma.platform.platformapi.pipeline.PipelineExecutionRepository.PipelineExecutionRow;
import com.diploma.platform.platformapi.pipeline.PipelineExecutionRepository.PipelineStageRow;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class PipelineService {

    private static final String EXECUTION_RUNNING = "RUNNING";
    private static final List<String> STAGES = List.of(
            "AI_GENERATE",
            "VALIDATE",
            "AI_REVIEW",
            "BUILD",
            "SANDBOX",
            "TEST");

    private final PipelineExecutionRepository repository;

    PipelineService(PipelineExecutionRepository repository) {
        this.repository = repository;
    }

    @Transactional
    StartPipelineResponse createExecution(UUID connectorId) {
        var version = repository.findLatestVersion(connectorId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Connector not found"));

        PipelineExecutionRow execution = repository.createExecution(
                connectorId,
                version.versionId(),
                EXECUTION_RUNNING,
                "BUILD");

        OffsetDateTime now = OffsetDateTime.now();
        for (String stage : STAGES) {
            StageStatus status = initialStatus(stage);
            OffsetDateTime startedAt = timestampFor(status, now);
            OffsetDateTime finishedAt = timestampFor(status, now);
            repository.createStage(execution.id(), stage, status, startedAt, finishedAt);
        }

        return new StartPipelineResponse(execution.id());
    }

    PipelineExecutionResponse findLatest(UUID connectorId) {
        PipelineExecutionRow execution = repository.findLatestByConnectorId(connectorId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Pipeline execution not found"));
        List<PipelineStageResponse> stages = repository.findStages(execution.id()).stream()
                .map(this::toResponse)
                .toList();

        return new PipelineExecutionResponse(
                execution.id(),
                execution.connectorId(),
                execution.versionId(),
                execution.status(),
                execution.currentStage(),
                stages);
    }

    private StageStatus initialStatus(String stage) {
        return switch (stage) {
            case "AI_GENERATE", "VALIDATE" -> StageStatus.SUCCESS;
            case "AI_REVIEW" -> StageStatus.SKIPPED;
            default -> StageStatus.PENDING;
        };
    }

    private OffsetDateTime timestampFor(StageStatus status, OffsetDateTime now) {
        return switch (status) {
            case SUCCESS, SKIPPED -> now;
            default -> null;
        };
    }

    private PipelineStageResponse toResponse(PipelineStageRow row) {
        return new PipelineStageResponse(row.name(), row.status());
    }
}

record StartPipelineResponse(UUID executionId) {
}

record PipelineExecutionResponse(UUID executionId, UUID connectorId, UUID versionId, String status, String currentStage,
        List<PipelineStageResponse> stages) {
}

record PipelineStageResponse(String name, String status) {
}
