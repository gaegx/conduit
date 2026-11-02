package com.diploma.platform.platformapi.pipeline;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.diploma.platform.events.EventEnvelope;
import com.diploma.platform.events.EventType;
import com.diploma.platform.events.PipelineStageName;
import com.diploma.platform.platformapi.connector.ConnectorService;
import com.diploma.platform.platformapi.deploy.DeployService;
import com.diploma.platform.platformapi.messaging.CommandPublisher;
import com.diploma.platform.platformapi.pipeline.PipelineExecutionRepository.ConnectorVersionRef;
import com.diploma.platform.platformapi.pipeline.PipelineExecutionRepository.PipelineExecutionRow;
import com.diploma.platform.platformapi.pipeline.PipelineExecutionRepository.PipelineStageRow;
import com.fasterxml.jackson.databind.JsonNode;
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
    private static final String EXECUTION_WAITING_INPUT = "WAITING_INPUT";

    private static final List<String> STAGES = List.of(
            "RESEARCH",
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
    private final ConnectorService connectorService;

    PipelineService(
            PipelineExecutionRepository repository,
            CommandPublisher commandPublisher,
            DeployService deployService,
            PipelineSseHub sseHub,
            ObjectMapper objectMapper,
            ConnectorService connectorService) {
        this.repository = repository;
        this.commandPublisher = commandPublisher;
        this.deployService = deployService;
        this.sseHub = sseHub;
        this.objectMapper = objectMapper;
        this.connectorService = connectorService;
    }

    @Transactional
    StartPipelineResponse createExecution(UUID connectorId) {
        ConnectorVersionRef version = repository.findLatestVersion(connectorId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Connector not found"));

        boolean needsResearch = version.needsResearch();
        String initialStage = needsResearch ? "RESEARCH" : "BUILD";
        PipelineExecutionRow execution = repository.createExecution(
                connectorId,
                version.versionId(),
                EXECUTION_RUNNING,
                initialStage);

        OffsetDateTime now = OffsetDateTime.now();
        for (String stage : STAGES) {
            StageStatus status = initialStatus(stage, needsResearch);
            OffsetDateTime startedAt = timestampFor(status, now);
            OffsetDateTime finishedAt = finishedTimestampFor(status, now);
            repository.createStage(execution.id(), stage, status, startedAt, finishedAt);
        }

        if (needsResearch) {
            repository.updateResearchState(version.versionId(), "RUNNING", null, null, null, null);
            updateStage(execution.id(), "RESEARCH", StageStatus.RUNNING, now);
            commandPublisher.publish(researchStartEnvelope(connectorId, version, execution, 0));
        } else {
            // YAML / pre-researched path: RESEARCH already SUCCESS
            commandPublisher.publish(sandboxStartEnvelope(connectorId, version, execution));
        }

        return new StartPipelineResponse(execution.id());
    }

    PipelineExecutionResponse findLatest(UUID connectorId) {
        PipelineExecutionRow execution = repository.findLatestByConnectorId(connectorId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Pipeline execution not found"));
        List<PipelineStageResponse> stages = repository.findStages(execution.id()).stream()
                .map(this::toResponse)
                .toList();
        JsonNode research = repository.findStageResult(execution.id(), "RESEARCH").orElse(null);

        return new PipelineExecutionResponse(
                execution.id(),
                execution.connectorId(),
                execution.versionId(),
                execution.status(),
                execution.currentStage(),
                stages,
                research);
    }

    @Transactional
    public ResearchAnswerResponse submitResearchAnswers(UUID connectorId, ResearchAnswersRequest request) {
        if (request == null || request.answers() == null || request.answers().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "answers are required");
        }

        PipelineExecutionRow execution = repository.findLatestByConnectorId(connectorId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Pipeline execution not found"));
        if (!EXECUTION_WAITING_INPUT.equals(execution.status())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Pipeline is not waiting for research input");
        }

        ConnectorVersionRef version = repository.findVersion(execution.versionId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Connector version not found"));

        ObjectNode input = version.researchInput() == null || version.researchInput().isNull()
                ? objectMapper.createObjectNode()
                : version.researchInput().deepCopy();
        ObjectNode answersNode = input.with("answers");
        for (Map.Entry<String, String> entry : request.answers().entrySet()) {
            ObjectNode answer = answersNode.putObject(entry.getKey());
            answer.put("value", entry.getValue());
        }
        int round = input.path("round").asInt(0) + 1;
        input.put("round", round);

        repository.mergeResearchInput(version.versionId(), input);
        OffsetDateTime now = OffsetDateTime.now();
        updateStage(execution.id(), "RESEARCH", StageStatus.RUNNING, now);
        repository.updateExecution(execution.id(), EXECUTION_RUNNING, "RESEARCH", null);
        sseHub.emit(execution.id(), "execution.updated", new PipelineExecutionEvent(execution.id(), EXECUTION_RUNNING));

        ConnectorVersionRef refreshed = repository.findVersion(execution.versionId()).orElse(version);
        commandPublisher.publish(researchStartEnvelope(connectorId, refreshed, execution, round));
        return new ResearchAnswerResponse(execution.id(), round);
    }

    @Transactional
    public void applyFact(EventEnvelope fact) {
        UUID executionId = UUID.fromString(fact.executionId());
        OffsetDateTime now = OffsetDateTime.now();

        switch (fact.type()) {
            case RESEARCH_FINISHED -> applyResearchFinished(fact, executionId, now);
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

    private void applyResearchFinished(EventEnvelope fact, UUID executionId, OffsetDateTime now) {
        String status = fact.payload().path("status").asText("");
        PipelineExecutionRow execution = repository.findExecution(executionId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Pipeline execution not found"));

        switch (status) {
            case "SUCCESS" -> {
                String manifestYaml = textOrNull(fact.payload(), "manifestYaml");
                if (manifestYaml == null) {
                    repository.updateResearchState(execution.versionId(), "FAILED", null, null, null, null);
                    repository.updateStageFailure(executionId, "RESEARCH",
                            "research.finished SUCCESS missing manifestYaml", now);
                    repository.updateExecution(executionId, EXECUTION_FAILED, "RESEARCH", now);
                    sseHub.emit(executionId, "stage.updated",
                            new PipelineStageResponse("RESEARCH", StageStatus.FAILED.name()));
                    sseHub.emit(executionId, "execution.finished",
                            new PipelineExecutionEvent(executionId, EXECUTION_FAILED));
                    return;
                }

                connectorService.applyResearchedManifest(
                        execution.connectorId(), execution.versionId(), manifestYaml);

                repository.updateResearchState(
                        execution.versionId(),
                        "SUCCESS",
                        textOrNull(fact.payload(), "resultUri"),
                        textOrNull(fact.payload(), "apiModelDigest"),
                        textOrNull(fact.payload(), "manifestDigest"),
                        null);
                repository.updateStagePayload(executionId, "RESEARCH", fact.payload(), null);
                updateStage(executionId, "RESEARCH", StageStatus.SUCCESS, now);
                updateStage(executionId, "AI_GENERATE", StageStatus.SUCCESS, now);
                updateStage(executionId, "VALIDATE", StageStatus.SUCCESS, now);
                updateStage(executionId, "AI_REVIEW", StageStatus.SKIPPED, now);
                repository.updateExecution(executionId, EXECUTION_RUNNING, "BUILD", null);

                ConnectorVersionRef version = repository.findVersion(execution.versionId())
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Version not found"));
                commandPublisher.publish(sandboxStartEnvelope(execution.connectorId(), version, execution));
            }
            case "NEEDS_INPUT" -> {
                repository.updateResearchState(
                        execution.versionId(),
                        "NEEDS_INPUT",
                        textOrNull(fact.payload(), "resultUri"),
                        textOrNull(fact.payload(), "apiModelDigest"),
                        textOrNull(fact.payload(), "manifestDigest"),
                        null);
                repository.updateStagePayload(executionId, "RESEARCH", fact.payload(), null);
                updateStage(executionId, "RESEARCH", StageStatus.WAITING, now);
                repository.updateExecution(executionId, EXECUTION_WAITING_INPUT, "RESEARCH", null);
                sseHub.emit(executionId, "research.needs_input", fact.payload());
                sseHub.emit(executionId, "execution.updated",
                        new PipelineExecutionEvent(executionId, EXECUTION_WAITING_INPUT));
            }
            case "FAILED" -> {
                repository.updateResearchState(execution.versionId(), "FAILED", null, null, null, null);
                String summary = fact.payload().path("error").path("message").asText(errorSummary(fact));
                repository.updateStageFailure(executionId, "RESEARCH", summary, now);
                repository.updateExecution(executionId, EXECUTION_FAILED, "RESEARCH", now);
                sseHub.emit(executionId, "stage.updated", new PipelineStageResponse("RESEARCH", StageStatus.FAILED.name()));
                sseHub.emit(executionId, "execution.finished", new PipelineExecutionEvent(executionId, EXECUTION_FAILED));
            }
            default -> {
                repository.updateStageFailure(executionId, "RESEARCH", "Unknown research status: " + status, now);
                repository.updateExecution(executionId, EXECUTION_FAILED, "RESEARCH", now);
            }
        }
    }

    private StageStatus initialStatus(String stage, boolean needsResearch) {
        return switch (stage) {
            case "RESEARCH" -> needsResearch ? StageStatus.PENDING : StageStatus.SUCCESS;
            case "AI_GENERATE", "VALIDATE" -> needsResearch ? StageStatus.PENDING : StageStatus.SUCCESS;
            case "AI_REVIEW" -> needsResearch ? StageStatus.PENDING : StageStatus.SKIPPED;
            default -> StageStatus.PENDING;
        };
    }

    private void updateStage(UUID executionId, String stage, StageStatus status, OffsetDateTime now) {
        repository.updateStageStatus(executionId, stage, status, startedAt(status, now), finishedAt(status, now));
        sseHub.emit(executionId, "stage.updated", new PipelineStageResponse(stage, status.name()));
    }

    private OffsetDateTime timestampFor(StageStatus status, OffsetDateTime now) {
        return switch (status) {
            case SUCCESS, SKIPPED -> now;
            default -> null;
        };
    }

    private OffsetDateTime finishedTimestampFor(StageStatus status, OffsetDateTime now) {
        return switch (status) {
            case SUCCESS, SKIPPED, FAILED -> now;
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
            case SUCCESS, FAILED, SKIPPED -> now;
            default -> null;
        };
    }

    private String logRef(EventEnvelope fact) {
        return fact.payload().hasNonNull("logRef") ? fact.payload().get("logRef").asText() : null;
    }

    private String errorSummary(EventEnvelope fact) {
        if (fact.payload().path("error").isObject()) {
            return fact.payload().path("error").path("message").asText(null);
        }
        return fact.payload().hasNonNull("error") ? fact.payload().get("error").asText() : null;
    }

    private static String textOrNull(JsonNode payload, String field) {
        JsonNode node = payload.get(field);
        if (node == null || node.isNull() || !node.isValueNode()) {
            return null;
        }
        String value = node.asText();
        return value == null || value.isBlank() ? null : value;
    }

    private PipelineStageResponse toResponse(PipelineStageRow row) {
        return new PipelineStageResponse(row.name(), row.status());
    }

    private EventEnvelope researchStartEnvelope(
            UUID connectorId,
            ConnectorVersionRef version,
            PipelineExecutionRow execution,
            int round) {
        ObjectNode payload = objectMapper.createObjectNode();
        payload.putNull("tenantId");
        payload.put("round", round);
        JsonNode input = version.researchInput() == null ? objectMapper.createObjectNode() : version.researchInput();
        payload.set("input", input);
        if (version.researchResultUri() != null) {
            ObjectNode inputCopy = input.deepCopy();
            inputCopy.put("priorResultUri", version.researchResultUri());
            payload.set("input", inputCopy);
        }

        return new EventEnvelope(
                UUID.randomUUID().toString(),
                EventType.RESEARCH_START,
                connectorId.toString(),
                execution.id().toString(),
                version.versionId().toString(),
                PipelineStageName.RESEARCH,
                Instant.now(),
                payload);
    }

    private EventEnvelope sandboxStartEnvelope(UUID connectorId,
            ConnectorVersionRef version,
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

record PipelineExecutionResponse(
        UUID executionId,
        UUID connectorId,
        UUID versionId,
        String status,
        String currentStage,
        List<PipelineStageResponse> stages,
        JsonNode research) {
}

record PipelineStageResponse(String name, String status) {
}

record PipelineLogEvent(String stage, Object payload) {
}

record PipelineExecutionEvent(UUID executionId, String status) {
}
