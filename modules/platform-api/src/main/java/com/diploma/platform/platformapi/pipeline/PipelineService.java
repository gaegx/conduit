package com.diploma.platform.platformapi.pipeline;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import com.diploma.platform.events.EventEnvelope;
import com.diploma.platform.events.EventType;
import com.diploma.platform.events.PipelineStageName;
import com.diploma.platform.platformapi.deploy.DeployService;
import com.diploma.platform.platformapi.messaging.CommandPublisher;
import com.diploma.platform.platformapi.pipeline.PipelineExecutionRepository.PipelineExecutionRow;
import com.diploma.platform.platformapi.pipeline.PipelineExecutionRepository.PipelineStageRow;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class PipelineService {

    private static final String EXECUTION_RUNNING = "RUNNING";
    private static final String EXECUTION_FAILED = "FAILED";
    private static final String EXECUTION_WAITING_APPROVAL = "WAITING_APPROVAL";
    private static final List<String> STAGES = List.of(
            "AI_GENERATE",
            "VALIDATE",
            "AI_REVIEW",
            "BUILD",
            "SANDBOX",
            "TEST",
            "ANALYZE",
            "QUALITY_GATES",
            "APPROVAL",
            "DEPLOY",
            "RUNNING");

    private final PipelineExecutionRepository repository;
    private final CommandPublisher commandPublisher;
    private final DeployService deployService;
    private final PipelineSseHub sseHub;
    private final ObjectMapper objectMapper;

    PipelineService(PipelineExecutionRepository repository, CommandPublisher commandPublisher,
            DeployService deployService, PipelineSseHub sseHub, ObjectMapper objectMapper) {
        this.repository = repository;
        this.commandPublisher = commandPublisher;
        this.deployService = deployService;
        this.sseHub = sseHub;
        this.objectMapper = objectMapper;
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

        commandPublisher.publish(sandboxStartEnvelope(connectorId, version, execution));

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

    @Transactional
    public void applyFact(EventEnvelope fact) {
        UUID executionId = UUID.fromString(fact.executionId());
        OffsetDateTime now = OffsetDateTime.now();

        switch (fact.type()) {
            case SANDBOX_STARTED -> {
                updateStage(executionId, "BUILD", StageStatus.SUCCESS, now);
                updateStage(executionId, "SANDBOX", StageStatus.RUNNING, now);
                repository.updateExecution(executionId, EXECUTION_RUNNING, "SANDBOX", null);
            }
            case SANDBOX_PROGRESS -> {
                repository.updateStagePayload(executionId, fact.stage().name(), fact.payload(), logRef(fact));
                sseHub.emit(executionId, "log.append", new PipelineLogEvent(fact.stage().name(), fact.payload()));
            }
            case TELEMETRY_EVENT, TELEMETRY_METRIC -> {
                sseHub.emit(executionId, "log.append", new PipelineLogEvent(fact.stage().name(), fact.payload()));
            }
            case SANDBOX_FINISHED -> {
                updateStage(executionId, "SANDBOX", StageStatus.SUCCESS, now);
                updateStage(executionId, "TEST", StageStatus.SUCCESS, now);
                updateStage(executionId, "ANALYZE", StageStatus.SUCCESS, now);
                updateStage(executionId, "QUALITY_GATES", StageStatus.SUCCESS, now);
                updateStage(executionId, "APPROVAL", StageStatus.WAITING, now);
                repository.updateExecution(executionId, EXECUTION_WAITING_APPROVAL, "APPROVAL", null);
            }
            case SANDBOX_FAILED -> {
                String stage = fact.stage().name();
                repository.updateStageFailure(executionId, stage, errorSummary(fact), now);
                repository.updateExecution(executionId, EXECUTION_FAILED, stage, now);
                sseHub.emit(executionId, "stage.updated", new PipelineStageResponse(stage, StageStatus.FAILED.name()));
                sseHub.emit(executionId, "execution.finished", new PipelineExecutionEvent(executionId, EXECUTION_FAILED));
            }
            case DEPLOY_FINISHED, ROLLBACK_FINISHED -> deployService.applyFact(fact);
            default -> {
            }
        }
    }

    private void updateStage(UUID executionId, String stage, StageStatus status, OffsetDateTime now) {
        repository.updateStageStatus(executionId, stage, status, startedAt(status, now), finishedAt(status, now));
        sseHub.emit(executionId, "stage.updated", new PipelineStageResponse(stage, status.name()));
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

    private OffsetDateTime startedAt(StageStatus status, OffsetDateTime now) {
        return switch (status) {
            case RUNNING, SUCCESS, FAILED, WAITING -> now;
            default -> null;
        };
    }

    private OffsetDateTime finishedAt(StageStatus status, OffsetDateTime now) {
        return switch (status) {
            case SUCCESS, FAILED -> now;
            default -> null;
        };
    }

    private String logRef(EventEnvelope fact) {
        return fact.payload().hasNonNull("logRef") ? fact.payload().get("logRef").asText() : null;
    }

    private String errorSummary(EventEnvelope fact) {
        return fact.payload().hasNonNull("error") ? fact.payload().get("error").asText() : null;
    }

    private PipelineStageResponse toResponse(PipelineStageRow row) {
        return new PipelineStageResponse(row.name(), row.status());
    }

    private EventEnvelope sandboxStartEnvelope(UUID connectorId,
            PipelineExecutionRepository.ConnectorVersionRef version,
            PipelineExecutionRow execution) {
        ObjectNode payload = objectMapper.createObjectNode();
        payload.put("mode", "SANDBOX");
        payload.set("manifest", version.manifest());
        payload.put("connectorId", connectorId.toString());
        payload.put("executionId", execution.id().toString());
        payload.put("versionId", version.versionId().toString());
        if (version.contentDigest() != null) {
            payload.put("contentDigest", version.contentDigest());
        }
        if (version.artifactUri() != null) {
            payload.put("artifactUri", version.artifactUri());
        }

        return new EventEnvelope(
                UUID.randomUUID().toString(),
                EventType.SANDBOX_START,
                connectorId.toString(),
                execution.id().toString(),
                version.versionId().toString(),
                PipelineStageName.SANDBOX,
                Instant.now(),
                payload);
    }
}

record StartPipelineResponse(UUID executionId) {
}

record PipelineExecutionResponse(UUID executionId, UUID connectorId, UUID versionId, String status, String currentStage,
        List<PipelineStageResponse> stages) {
}

record PipelineStageResponse(String name, String status) {
}

record PipelineLogEvent(String stage, Object payload) {
}

record PipelineExecutionEvent(UUID executionId, String status) {
}
