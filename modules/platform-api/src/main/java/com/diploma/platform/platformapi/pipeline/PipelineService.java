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

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;

@Service
public class PipelineService {

    private static final Logger log = LoggerFactory.getLogger(PipelineService.class);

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
    private final PipelineStageRunner stageRunner;
    private final ApprovalMailService approvalMailService;
    private final com.diploma.platform.platformapi.connector.ConnectorChatService chatService;

    PipelineService(
            PipelineExecutionRepository repository,
            CommandPublisher commandPublisher,
            DeployService deployService,
            PipelineSseHub sseHub,
            ObjectMapper objectMapper,
            ConnectorService connectorService,
            PipelineStageRunner stageRunner,
            ApprovalMailService approvalMailService,
            com.diploma.platform.platformapi.connector.ConnectorChatService chatService) {
        this.repository = repository;
        this.commandPublisher = commandPublisher;
        this.deployService = deployService;
        this.sseHub = sseHub;
        this.objectMapper = objectMapper;
        this.connectorService = connectorService;
        this.stageRunner = stageRunner;
        this.approvalMailService = approvalMailService;
        this.chatService = chatService;
    }

    @Transactional
    public StartPipelineResponse createExecution(UUID connectorId) {
        chatService.requireResolved(connectorId);
        ConnectorVersionRef version = repository.findLatestVersion(connectorId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Connector not found"));

        boolean needsResearch = version.needsResearch();
        String initialStage = needsResearch ? "RESEARCH" : "AI_GENERATE";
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
            runPreSandboxAndStart(execution, version);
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
            if (entry.getKey().startsWith("paramsHints.") && entry.getValue() != null && !entry.getValue().isBlank()) {
                input.with("paramsHints").put(entry.getKey().substring("paramsHints.".length()), entry.getValue().trim());
            }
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
    public void retractResearchAnswer(UUID connectorId, String field) {
        if (field == null || field.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Answer field is required");
        }
        PipelineExecutionRow execution = repository.findLatestByConnectorId(connectorId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "Answer can no longer be undone"));
        if (!canRewindResearch(execution)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Answer can no longer be undone");
        }

        ConnectorVersionRef version = repository.findVersion(execution.versionId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Connector version not found"));
        ObjectNode input = version.researchInput() == null || version.researchInput().isNull()
                ? objectMapper.createObjectNode()
                : version.researchInput().deepCopy();
        if (input.path("answers").isObject()) {
            ((ObjectNode) input.get("answers")).remove(field);
        }
        if (field.startsWith("paramsHints.") && input.path("paramsHints").isObject()) {
            ((ObjectNode) input.get("paramsHints")).remove(field.substring("paramsHints.".length()));
        }
        int round = input.path("round").asInt(0) + 1;
        input.put("round", round);

        repository.mergeResearchInput(version.versionId(), input);
        repository.resetStagesAfterResearch(execution.id());
        OffsetDateTime now = OffsetDateTime.now();
        updateStage(execution.id(), "RESEARCH", StageStatus.RUNNING, now);
        repository.updateExecution(execution.id(), EXECUTION_RUNNING, "RESEARCH", null);
        sseHub.emit(execution.id(), "execution.updated", new PipelineExecutionEvent(execution.id(), EXECUTION_RUNNING));

        ConnectorVersionRef refreshed = repository.findVersion(execution.versionId()).orElse(version);
        commandPublisher.publish(researchStartEnvelope(connectorId, refreshed, execution, round));
    }

    public boolean canRewindResearch(UUID connectorId) {
        return repository.findLatestByConnectorId(connectorId).map(this::canRewindResearch).orElse(false);
    }

    @Transactional
    public void failWaitingApproval(UUID connectorId, String reason) {
        PipelineExecutionRow execution = repository.findLatestByConnectorId(connectorId).orElse(null);
        if (execution == null || !EXECUTION_WAITING_APPROVAL.equals(execution.status())) {
            return;
        }
        OffsetDateTime now = OffsetDateTime.now();
        repository.updateStageFailure(execution.id(), "APPROVAL", reason, now);
        repository.updateExecution(execution.id(), EXECUTION_FAILED, "APPROVAL", now);
        sseHub.emit(execution.id(), "stage.updated", new PipelineStageResponse("APPROVAL", StageStatus.FAILED.name(), reason));
        sseHub.emit(execution.id(), "execution.finished", new PipelineExecutionEvent(execution.id(), EXECUTION_FAILED));
    }

    private boolean canRewindResearch(PipelineExecutionRow execution) {
        if (EXECUTION_WAITING_INPUT.equals(execution.status())
                || EXECUTION_WAITING_APPROVAL.equals(execution.status())
                || EXECUTION_FAILED.equals(execution.status())) {
            return true;
        }
        return EXECUTION_RUNNING.equals(execution.status()) && "RESEARCH".equals(execution.currentStage());
    }

    @Transactional
    public void applyFact(EventEnvelope fact) {
        if (!isUuid(fact.executionId())) {
            return;
        }
        UUID executionId = UUID.fromString(fact.executionId());
        OffsetDateTime now = OffsetDateTime.now();

        switch (fact.type()) {
            case RESEARCH_FINISHED -> {
                if (acceptResearchFact(fact, executionId)) {
                    applyResearchFinished(fact, executionId, now);
                }
            }
            case SANDBOX_STARTED -> {
                if (!acceptSandboxFact(executionId)) {
                    return;
                }
                updateStage(executionId, "SANDBOX", StageStatus.RUNNING, now);
                repository.updateExecution(executionId, EXECUTION_RUNNING, "SANDBOX", null);
            }
            case SANDBOX_PROGRESS -> {
                if (!acceptSandboxFact(executionId)) {
                    return;
                }
                repository.updateStagePayload(executionId, fact.stage().name(), fact.payload(), logRef(fact));
                sseHub.emit(executionId, "log.append", new PipelineLogEvent(fact.stage().name(), fact.payload()));
            }
            case TELEMETRY_EVENT, TELEMETRY_METRIC -> {
                // Per-record telemetry lives in analytics; persisting it here would grow pipeline_logs without bound.
                sseHub.emit(executionId, "telemetry.append", new PipelineLogEvent(fact.stage().name(), fact.payload()));
            }
            case SANDBOX_FINISHED -> {
                if (acceptSandboxFact(executionId)) {
                    applySandboxFinished(fact, executionId, now);
                }
            }
            case SANDBOX_FAILED -> {
                if (!acceptSandboxFact(executionId)) {
                    return;
                }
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

    private void applySandboxFinished(EventEnvelope fact, UUID executionId, OffsetDateTime now) {
        JsonNode payload = fact.payload() == null ? objectMapper.createObjectNode() : fact.payload();
        updateStage(executionId, "SANDBOX", StageStatus.SUCCESS, now);

        String testFailure = sandboxTestFailure(payload);
        if (testFailure != null) {
            repository.updateStageFailure(executionId, "TEST", testFailure, now);
            repository.updateExecution(executionId, EXECUTION_FAILED, "TEST", now);
            sseHub.emit(executionId, "stage.updated", new PipelineStageResponse("TEST", StageStatus.FAILED.name()));
            sseHub.emit(executionId, "execution.finished", new PipelineExecutionEvent(executionId, EXECUTION_FAILED));
            return;
        }

        updateStage(executionId, "TEST", StageStatus.SUCCESS, now);
        ObjectNode analysis = analyzeSummary(payload);
        updateStage(executionId, "ANALYZE", StageStatus.SUCCESS, now);
        repository.updateStagePayload(executionId, "ANALYZE", analysis, null);

        QualityGateResult gates = evaluateQualityGates(executionId, analysis);
        repository.updateStagePayload(executionId, "QUALITY_GATES", gates.result(), null);
        if (!gates.passed()) {
            repository.updateStageFailure(executionId, "QUALITY_GATES", gates.summary(), now);
            repository.updateExecution(executionId, EXECUTION_FAILED, "QUALITY_GATES", now);
            sseHub.emit(executionId, "stage.updated",
                    new PipelineStageResponse("QUALITY_GATES", StageStatus.FAILED.name()));
            sseHub.emit(executionId, "execution.finished", new PipelineExecutionEvent(executionId, EXECUTION_FAILED));
            return;
        }

        updateStage(executionId, "QUALITY_GATES", StageStatus.SUCCESS, now);
        updateStage(executionId, "APPROVAL", StageStatus.WAITING, now);
        repository.updateExecution(executionId, EXECUTION_WAITING_APPROVAL, "APPROVAL", null);
        scheduleApprovalNotification(executionId);
    }

    private void scheduleApprovalNotification(UUID executionId) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    notifyApprovalOwner(executionId);
                }
            });
            return;
        }
        notifyApprovalOwner(executionId);
    }

    private void notifyApprovalOwner(UUID executionId) {
        try {
            approvalMailService.notifyIfNeeded(executionId);
        } catch (RuntimeException ex) {
            log.warn("Approval mail notification failed for execution {}", executionId, ex);
        }
    }

    private String sandboxTestFailure(JsonNode payload) {
        if (payload == null || !payload.hasNonNull("status")) {
            return "SANDBOX_FINISHED payload is missing status";
        }
        String status = payload.path("status").asText("");
        if (!"finished".equalsIgnoreCase(status) && !"success".equalsIgnoreCase(status)) {
            return "SANDBOX_FINISHED payload status is not finished/success";
        }
        if (payload.has("requests") && payload.get("requests").canConvertToLong() && payload.get("requests").asLong() <= 0) {
            return "SANDBOX_FINISHED recorded zero requests";
        }
        if (payload.has("successes") && payload.get("successes").canConvertToLong() && payload.get("successes").asLong() <= 0) {
            return "SANDBOX_FINISHED recorded zero successful requests";
        }
        return null;
    }

    private ObjectNode analyzeSummary(JsonNode payload) {
        ObjectNode summary = objectMapper.createObjectNode();
        summary.put("kind", "sandbox-measurements");
        if (payload.hasNonNull("instanceId")) {
            summary.put("instanceId", payload.get("instanceId").asText());
        }
        if (payload.hasNonNull("status")) {
            summary.put("status", payload.get("status").asText());
        }
        copyNumber(payload, summary, "requests");
        copyNumber(payload, summary, "successes");
        copyNumber(payload, summary, "errors");
        Double successRatio = numberOrNull(payload, "successRatio");
        Double errorRate = numberOrNull(payload, "errorRate");
        Long requests = longOrNull(payload, "requests");
        Long successes = longOrNull(payload, "successes");
        Long errors = longOrNull(payload, "errors");
        if (successRatio == null && requests != null && requests > 0 && successes != null) {
            successRatio = (double) successes / (double) requests;
        }
        if (errorRate == null && requests != null && requests > 0 && errors != null) {
            errorRate = (double) errors / (double) requests;
        }
        if (successRatio != null) {
            summary.put("successRatio", successRatio);
        }
        if (errorRate != null) {
            summary.put("errorRate", errorRate);
        }
        return summary;
    }

    private static void copyNumber(JsonNode payload, ObjectNode summary, String field) {
        if (payload.has(field) && payload.get(field).isNumber()) {
            summary.set(field, payload.get(field));
        }
    }

    private static Long longOrNull(JsonNode node, String field) {
        if (node == null || !node.has(field) || !node.get(field).canConvertToLong()) {
            return null;
        }
        return node.get(field).asLong();
    }

    private QualityGateResult evaluateQualityGates(UUID executionId, JsonNode payload) {
        JsonNode quality = qualityConfig(executionId);
        ObjectNode result = objectMapper.createObjectNode();
        result.put("passed", true);

        if (quality == null || quality.isMissingNode() || quality.isNull() || !quality.isObject() || quality.isEmpty()) {
            result.put("reason", "quality config absent");
            return new QualityGateResult(true, result, null);
        }

        Double minSuccessRatio = numberOrNull(quality, "minSuccessRatio");
        Double maxErrorRate = numberOrNull(quality, "maxErrorRate");
        boolean requiresFacts = minSuccessRatio != null || maxErrorRate != null;
        boolean hasSuccessRatio = numberOrNull(payload, "successRatio") != null;
        boolean hasErrorRate = numberOrNull(payload, "errorRate") != null;
        if (requiresFacts && !hasSuccessRatio && !hasErrorRate) {
            result.put("passed", false);
            String summary = "SANDBOX_FINISHED payload is missing successRatio and errorRate required by spec.quality";
            result.put("reason", summary);
            return new QualityGateResult(false, result, summary);
        }
        SandboxFacts facts = sandboxFacts(payload);
        result.put("successRatio", facts.successRatio());
        result.put("errorRate", facts.errorRate());
        if (minSuccessRatio != null) {
            result.put("minSuccessRatio", minSuccessRatio);
        }
        if (maxErrorRate != null) {
            result.put("maxErrorRate", maxErrorRate);
        }

        if (minSuccessRatio != null && facts.successRatio() < minSuccessRatio) {
            result.put("passed", false);
            String summary = "successRatio " + facts.successRatio() + " < minSuccessRatio " + minSuccessRatio;
            result.put("reason", summary);
            return new QualityGateResult(false, result, summary);
        }
        if (maxErrorRate != null && facts.errorRate() > maxErrorRate) {
            result.put("passed", false);
            String summary = "errorRate " + facts.errorRate() + " > maxErrorRate " + maxErrorRate;
            result.put("reason", summary);
            return new QualityGateResult(false, result, summary);
        }
        return new QualityGateResult(true, result, null);
    }

    private JsonNode qualityConfig(UUID executionId) {
        PipelineExecutionRow execution = repository.findExecution(executionId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Pipeline execution not found"));
        ConnectorVersionRef version = repository.findVersion(execution.versionId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Connector version not found"));
        JsonNode manifest = version.manifest();
        if (manifest == null || manifest.isNull()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Connector version manifest is missing");
        }
        return manifest.path("spec").path("quality");
    }

    private SandboxFacts sandboxFacts(JsonNode payload) {
        Double successRatio = numberOrNull(payload, "successRatio");
        Double errorRate = numberOrNull(payload, "errorRate");
        if (successRatio == null && errorRate != null) {
            successRatio = 1.0 - errorRate;
        }
        if (errorRate == null && successRatio != null) {
            errorRate = 1.0 - successRatio;
        }
        if (successRatio == null) {
            successRatio = 1.0;
        }
        if (errorRate == null) {
            errorRate = 0.0;
        }
        return new SandboxFacts(successRatio, errorRate);
    }

    private static Double numberOrNull(JsonNode node, String field) {
        if (node == null || !node.has(field) || !node.get(field).isNumber()) {
            return null;
        }
        return node.get(field).asDouble();
    }

    private boolean acceptResearchFact(EventEnvelope fact, UUID executionId) {
        PipelineExecutionRow execution = repository.findExecution(executionId).orElse(null);
        if (execution == null
                || !EXECUTION_RUNNING.equals(execution.status())
                || !"RESEARCH".equals(execution.currentStage())) {
            return false;
        }
        if (fact.payload() == null || !fact.payload().has("round")) {
            return true;
        }
        ConnectorVersionRef version = repository.findVersion(execution.versionId()).orElse(null);
        int expected = version == null || version.researchInput() == null
                ? 0
                : version.researchInput().path("round").asInt(0);
        return fact.payload().path("round").asInt() == expected;
    }

    private boolean acceptSandboxFact(UUID executionId) {
        PipelineExecutionRow execution = repository.findExecution(executionId).orElse(null);
        if (execution == null || !EXECUTION_RUNNING.equals(execution.status())) {
            return false;
        }
        if (!"RESEARCH".equals(execution.currentStage())) {
            return true;
        }
        ConnectorVersionRef version = repository.findVersion(execution.versionId()).orElse(null);
        return version != null && "SUCCESS".equalsIgnoreCase(version.researchStatus());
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
                if (fact.payload().path("paramsHints").isObject()) {
                    repository.mergeParamsHints(execution.versionId(), fact.payload().path("paramsHints"));
                }

                repository.updateResearchState(
                        execution.versionId(),
                        "SUCCESS",
                        textOrNull(fact.payload(), "resultUri"),
                        textOrNull(fact.payload(), "apiModelDigest"),
                        textOrNull(fact.payload(), "manifestDigest"),
                        null);
                repository.updateStagePayload(executionId, "RESEARCH", fact.payload(), null);
                updateStage(executionId, "RESEARCH", StageStatus.SUCCESS, now);

                ConnectorVersionRef version = repository.findVersion(execution.versionId())
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Version not found"));
                runPreSandboxAndStart(execution, version);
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
                sseHub.emit(executionId, "stage.updated",
                        new PipelineStageResponse("RESEARCH", StageStatus.FAILED.name(), summary));
                sseHub.emit(executionId, "execution.finished", new PipelineExecutionEvent(executionId, EXECUTION_FAILED));
            }
            default -> {
                repository.updateStageFailure(executionId, "RESEARCH", "Unknown research status: " + status, now);
                repository.updateExecution(executionId, EXECUTION_FAILED, "RESEARCH", now);
            }
        }
    }

    private void runPreSandboxAndStart(PipelineExecutionRow execution, ConnectorVersionRef version) {
        try {
            ConnectorVersionRef ready = stageRunner.run(execution.id(), version);
            commandPublisher.publish(sandboxStartEnvelope(execution.connectorId(), ready, execution));
        } catch (StageExecutionException e) {
            OffsetDateTime failedAt = OffsetDateTime.now();
            repository.updateStageFailure(execution.id(), e.stage(), e.getMessage(), failedAt);
            repository.updateExecution(execution.id(), EXECUTION_FAILED, e.stage(), failedAt);
            sseHub.emit(execution.id(), "stage.updated", new PipelineStageResponse(e.stage(), StageStatus.FAILED.name()));
            sseHub.emit(execution.id(), "execution.finished", new PipelineExecutionEvent(execution.id(), EXECUTION_FAILED));
        }
    }

    private StageStatus initialStatus(String stage, boolean needsResearch) {
        return switch (stage) {
            case "RESEARCH" -> needsResearch ? StageStatus.PENDING : StageStatus.SUCCESS;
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

    private static boolean isUuid(String value) {
        if (value == null || value.isBlank()) {
            return false;
        }
        try {
            UUID.fromString(value);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static String textOrNull(JsonNode payload, String field) {
        JsonNode node = payload.get(field);
        if (node == null || node.isNull() || !node.isValueNode()) {
            return null;
        }
        String value = node.asText();
        return value == null || value.isBlank() ? null : value;
    }

    private JsonNode paramsFrom(ConnectorVersionRef version) {
        if (version.researchInput() != null && version.researchInput().path("paramsHints").isObject()) {
            return version.researchInput().get("paramsHints");
        }
        return objectMapper.createObjectNode();
    }

    private PipelineStageResponse toResponse(PipelineStageRow row) {
        return new PipelineStageResponse(row.name(), row.status(), row.errorSummary());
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
        ObjectNode inputCopy = input.deepCopy();
        String connectorName = connectorService.connectorName(connectorId);
        if (connectorName != null && !connectorName.isBlank()) {
            inputCopy.put("connectorName", connectorName);
        }
        if (version.researchResultUri() != null) {
            inputCopy.put("priorResultUri", version.researchResultUri());
        }
        payload.set("input", inputCopy);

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
        payload.set("params", paramsFrom(version));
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

record PipelineStageResponse(String name, String status, String errorSummary) {
    PipelineStageResponse(String name, String status) {
        this(name, status, null);
    }
}

record PipelineLogEvent(String stage, Object payload) {
}

record PipelineExecutionEvent(UUID executionId, String status) {
}

record QualityGateResult(boolean passed, ObjectNode result, String summary) {
}

record SandboxFacts(double successRatio, double errorRate) {
}
