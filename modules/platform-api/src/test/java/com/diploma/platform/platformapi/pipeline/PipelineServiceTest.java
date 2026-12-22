package com.diploma.platform.platformapi.pipeline;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.diploma.platform.events.EventEnvelope;
import com.diploma.platform.events.EventType;
import com.diploma.platform.events.PipelineStageName;
import com.diploma.platform.platformapi.connector.ConnectorService;
import com.diploma.platform.platformapi.deploy.DeployService;
import com.diploma.platform.platformapi.messaging.CommandPublisher;
import com.diploma.platform.platformapi.pipeline.PipelineExecutionRepository.ConnectorVersionRef;
import com.diploma.platform.platformapi.pipeline.PipelineExecutionRepository.PipelineExecutionRow;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

class PipelineServiceTest {

    private final PipelineExecutionRepository repository = mock(PipelineExecutionRepository.class);
    private final CommandPublisher commandPublisher = mock(CommandPublisher.class);
    private final DeployService deployService = mock(DeployService.class);
    private final PipelineSseHub sseHub = mock(PipelineSseHub.class);
    private final ConnectorService connectorService = mock(ConnectorService.class);
    private final PipelineStageRunner stageRunner = mock(PipelineStageRunner.class);
    private final ApprovalMailService approvalMailService = mock(ApprovalMailService.class);
    private final com.diploma.platform.platformapi.connector.ConnectorChatService chatService =
            mock(com.diploma.platform.platformapi.connector.ConnectorChatService.class);
    private final ObjectMapper objectMapper = new ObjectMapper();
    private PipelineService service;

    @BeforeEach
    void setUp() {
        service = new PipelineService(
                repository,
                commandPublisher,
                deployService,
                sseHub,
                objectMapper,
                connectorService,
                stageRunner,
                approvalMailService,
                chatService);
        when(stageRunner.run(any(), any())).thenAnswer(invocation -> invocation.getArgument(1));
    }

    @Test
    void startPipelineForwardsResearchParamsHintsToSandboxCommand() {
        UUID connectorId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();
        UUID executionId = UUID.randomUUID();
        ObjectNode researchInput = objectMapper.createObjectNode();
        researchInput.putObject("paramsHints").put("city", "Moscow");
        ConnectorVersionRef version = version(connectorId, versionId, researchInput, "SUCCESS");
        when(repository.findLatestVersion(connectorId)).thenReturn(Optional.of(version));
        when(repository.createExecution(any(), any(), any(), any()))
                .thenReturn(execution(executionId, connectorId, versionId, "RUNNING", "AI_GENERATE"));

        service.createExecution(connectorId);

        ArgumentCaptor<EventEnvelope> captor = ArgumentCaptor.forClass(EventEnvelope.class);
        verify(commandPublisher).publish(captor.capture());
        assertThat(captor.getValue().payload().path("params").path("city").asText()).isEqualTo("Moscow");
    }

    @Test
    void submitResearchAnswersContinuesAfterEarlierClarifications() {
        UUID connectorId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();
        UUID executionId = UUID.randomUUID();
        ObjectNode researchInput = objectMapper.createObjectNode();
        researchInput.put("round", 3);
        ConnectorVersionRef version = version(connectorId, versionId, researchInput, "NEEDS_INPUT");
        when(repository.findLatestByConnectorId(connectorId))
                .thenReturn(Optional.of(execution(executionId, connectorId, versionId, "WAITING_INPUT", "RESEARCH")));
        when(repository.findVersion(versionId)).thenReturn(Optional.of(version));

        var response = service.submitResearchAnswers(
                connectorId, new ResearchAnswersRequest(Map.of("transportHint", "http")));

        assertThat(response.round()).isEqualTo(4);
        verify(repository).mergeResearchInput(eq(versionId), any());
        verify(commandPublisher).publish(any());
    }

    @Test
    void retractResearchAnswerRemovesTheLastFieldAndRestartsResearch() {
        UUID connectorId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();
        UUID executionId = UUID.randomUUID();
        ObjectNode researchInput = objectMapper.createObjectNode();
        researchInput.put("round", 2);
        researchInput.putObject("answers").putObject("transportHint").put("value", "websocket");
        researchInput.with("answers").putObject("paramsHints.symbol").put("value", "BTCUSDT");
        researchInput.putObject("paramsHints").put("symbol", "BTCUSDT");
        ConnectorVersionRef version = version(connectorId, versionId, researchInput, "NEEDS_INPUT");
        when(repository.findLatestByConnectorId(connectorId))
                .thenReturn(Optional.of(execution(executionId, connectorId, versionId, "WAITING_INPUT", "RESEARCH")));
        when(repository.findVersion(versionId)).thenReturn(Optional.of(version));
        when(connectorService.connectorName(connectorId)).thenReturn("Binance avg price");

        service.retractResearchAnswer(connectorId, "paramsHints.symbol");

        ArgumentCaptor<JsonNode> input = ArgumentCaptor.forClass(JsonNode.class);
        verify(repository).mergeResearchInput(eq(versionId), input.capture());
        assertThat(input.getValue().path("answers").has("paramsHints.symbol")).isFalse();
        assertThat(input.getValue().path("answers").path("transportHint").path("value").asText()).isEqualTo("websocket");
        assertThat(input.getValue().path("paramsHints").has("symbol")).isFalse();
        assertThat(input.getValue().path("round").asInt()).isEqualTo(3);
        verify(repository).resetStagesAfterResearch(executionId);
        verify(commandPublisher).publish(any());
    }

    @Test
    void staleResearchResultIsIgnoredAfterTheAnswerRoundChanges() {
        UUID connectorId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();
        UUID executionId = UUID.randomUUID();
        ObjectNode researchInput = objectMapper.createObjectNode();
        researchInput.put("round", 4);
        when(repository.findExecution(executionId))
                .thenReturn(Optional.of(execution(executionId, connectorId, versionId, "RUNNING", "RESEARCH")));
        when(repository.findVersion(versionId))
                .thenReturn(Optional.of(version(connectorId, versionId, researchInput, "RUNNING")));

        ObjectNode payload = objectMapper.createObjectNode();
        payload.put("status", "NEEDS_INPUT");
        payload.put("round", 3);
        EventEnvelope fact = new EventEnvelope(
                UUID.randomUUID().toString(),
                com.diploma.platform.events.EventType.RESEARCH_FINISHED,
                connectorId.toString(),
                executionId.toString(),
                versionId.toString(),
                com.diploma.platform.events.PipelineStageName.RESEARCH,
                java.time.Instant.now(),
                payload);

        service.applyFact(fact);

        verify(repository, never()).updateExecution(eq(executionId), eq("WAITING_INPUT"), eq("RESEARCH"), isNull());
    }

    @Test
    void researchNeedsInputAfterEarlierClarificationsKeepsWaiting() {
        UUID connectorId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();
        UUID executionId = UUID.randomUUID();
        ObjectNode researchInput = objectMapper.createObjectNode();
        researchInput.put("round", 3);
        when(repository.findExecution(executionId))
                .thenReturn(Optional.of(execution(executionId, connectorId, versionId, "RUNNING", "RESEARCH")));
        when(repository.findVersion(versionId))
                .thenReturn(Optional.of(version(connectorId, versionId, researchInput, "RUNNING")));

        ObjectNode payload = objectMapper.createObjectNode();
        payload.put("status", "NEEDS_INPUT");
        EventEnvelope fact = new EventEnvelope(
                UUID.randomUUID().toString(),
                com.diploma.platform.events.EventType.RESEARCH_FINISHED,
                connectorId.toString(),
                executionId.toString(),
                versionId.toString(),
                com.diploma.platform.events.PipelineStageName.RESEARCH,
                java.time.Instant.now(),
                payload);

        service.applyFact(fact);

        verify(repository).updateExecution(
                org.mockito.ArgumentMatchers.eq(executionId),
                org.mockito.ArgumentMatchers.eq("WAITING_INPUT"),
                org.mockito.ArgumentMatchers.eq("RESEARCH"),
                isNull());
        verify(repository, never()).updateStageFailure(
                org.mockito.ArgumentMatchers.eq(executionId),
                org.mockito.ArgumentMatchers.eq("RESEARCH"),
                org.mockito.ArgumentMatchers.contains("clarification"),
                any());
    }

    @Test
    void sandboxFinishedOpensApprovalWhenQualityGatesPass() {
        UUID connectorId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();
        UUID executionId = UUID.randomUUID();
        stubSandboxExecution(connectorId, versionId, executionId, qualityManifest(0.95, 0.05));

        ObjectNode payload = objectMapper.createObjectNode();
        payload.put("instanceId", "instance-1");
        payload.put("status", "finished");
        payload.put("successRatio", 0.99);
        payload.put("errorRate", 0.01);

        service.applyFact(sandboxFinished(connectorId, executionId, versionId, payload));

        verify(repository).updateStageStatus(eq(executionId), eq("TEST"), eq(StageStatus.SUCCESS), any(), any());
        verify(repository).updateStageStatus(eq(executionId), eq("ANALYZE"), eq(StageStatus.SUCCESS), any(), any());
        verify(repository).updateStagePayload(eq(executionId), eq("ANALYZE"), any(JsonNode.class), isNull());
        verify(repository).updateStageStatus(eq(executionId), eq("QUALITY_GATES"), eq(StageStatus.SUCCESS), any(), any());
        verify(repository).updateStageStatus(eq(executionId), eq("APPROVAL"), eq(StageStatus.WAITING), any(), any());
        verify(repository).updateExecution(eq(executionId), eq("WAITING_APPROVAL"), eq("APPROVAL"), isNull());
        verify(repository, never()).updateStageFailure(eq(executionId), eq("QUALITY_GATES"), any(), any());
        verify(approvalMailService).notifyIfNeeded(executionId);
    }

    @Test
    void sandboxFinishedPassesQualityGatesWhenConfigAbsent() {
        UUID connectorId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();
        UUID executionId = UUID.randomUUID();
        stubSandboxExecution(connectorId, versionId, executionId, objectMapper.createObjectNode());

        ObjectNode payload = objectMapper.createObjectNode();
        payload.put("instanceId", "instance-1");
        payload.put("status", "finished");

        service.applyFact(sandboxFinished(connectorId, executionId, versionId, payload));

        verify(repository).updateStageStatus(eq(executionId), eq("QUALITY_GATES"), eq(StageStatus.SUCCESS), any(), any());
        verify(repository).updateStageStatus(eq(executionId), eq("APPROVAL"), eq(StageStatus.WAITING), any(), any());
        verify(repository).updateExecution(eq(executionId), eq("WAITING_APPROVAL"), eq("APPROVAL"), isNull());
        verify(approvalMailService).notifyIfNeeded(executionId);
    }

    @Test
    void sandboxFinishedFailsQualityGatesWhenPayloadSuccessRatioBelowThreshold() {
        UUID connectorId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();
        UUID executionId = UUID.randomUUID();
        stubSandboxExecution(connectorId, versionId, executionId, qualityManifest(0.95, null));

        ObjectNode payload = objectMapper.createObjectNode();
        payload.put("instanceId", "instance-1");
        payload.put("status", "finished");
        payload.put("successRatio", 0.4);

        service.applyFact(sandboxFinished(connectorId, executionId, versionId, payload));

        verify(repository).updateStageStatus(eq(executionId), eq("TEST"), eq(StageStatus.SUCCESS), any(), any());
        verify(repository).updateStageStatus(eq(executionId), eq("ANALYZE"), eq(StageStatus.SUCCESS), any(), any());
        verify(repository).updateStageFailure(eq(executionId), eq("QUALITY_GATES"), any(), any());
        verify(repository).updateExecution(eq(executionId), eq("FAILED"), eq("QUALITY_GATES"), any());
        verify(repository, never()).updateStageStatus(eq(executionId), eq("QUALITY_GATES"), eq(StageStatus.SUCCESS), any(), any());
        verify(repository, never()).updateStageStatus(eq(executionId), eq("APPROVAL"), eq(StageStatus.WAITING), any(), any());
        verify(repository, never()).updateExecution(eq(executionId), eq("WAITING_APPROVAL"), eq("APPROVAL"), isNull());
        verify(approvalMailService, never()).notifyIfNeeded(executionId);
    }

    @Test
    void sandboxFinishedFailsQualityGatesWhenPayloadErrorRateExceedsMax() {
        UUID connectorId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();
        UUID executionId = UUID.randomUUID();
        stubSandboxExecution(connectorId, versionId, executionId, qualityManifest(null, 0.05));

        ObjectNode payload = objectMapper.createObjectNode();
        payload.put("instanceId", "instance-1");
        payload.put("status", "finished");
        payload.put("errorRate", 0.2);

        service.applyFact(sandboxFinished(connectorId, executionId, versionId, payload));

        verify(repository).updateStageFailure(eq(executionId), eq("QUALITY_GATES"), any(), any());
        verify(repository).updateExecution(eq(executionId), eq("FAILED"), eq("QUALITY_GATES"), any());
        verify(repository, never()).updateStageStatus(eq(executionId), eq("APPROVAL"), eq(StageStatus.WAITING), any(), any());
    }

    @Test
    void sandboxFinishedFailsQualityGatesWhenQualityConfigPresentAndRatiosMissing() {
        UUID connectorId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();
        UUID executionId = UUID.randomUUID();
        stubSandboxExecution(connectorId, versionId, executionId, qualityManifest(0.95, 0.05));

        ObjectNode payload = objectMapper.createObjectNode();
        payload.put("instanceId", "instance-1");
        payload.put("status", "finished");

        service.applyFact(sandboxFinished(connectorId, executionId, versionId, payload));

        ArgumentCaptor<String> summary = ArgumentCaptor.forClass(String.class);
        verify(repository).updateStageFailure(eq(executionId), eq("QUALITY_GATES"), summary.capture(), any());
        assertThat(summary.getValue()).containsIgnoringCase("successRatio").containsIgnoringCase("errorRate");
        verify(repository).updateExecution(eq(executionId), eq("FAILED"), eq("QUALITY_GATES"), any());
        verify(repository, never()).updateStageStatus(eq(executionId), eq("QUALITY_GATES"), eq(StageStatus.SUCCESS), any(), any());
        verify(repository, never()).updateStageStatus(eq(executionId), eq("APPROVAL"), eq(StageStatus.WAITING), any(), any());
    }

    @Test
    void sandboxFinishedFailsTestWhenPayloadStatusIsNotSuccess() {
        UUID connectorId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();
        UUID executionId = UUID.randomUUID();
        stubSandboxExecution(connectorId, versionId, executionId, qualityManifest(0.95, 0.05));

        ObjectNode payload = objectMapper.createObjectNode();
        payload.put("instanceId", "instance-1");
        payload.put("status", "failed");

        service.applyFact(sandboxFinished(connectorId, executionId, versionId, payload));

        verify(repository).updateStageFailure(eq(executionId), eq("TEST"), any(), any());
        verify(repository).updateExecution(eq(executionId), eq("FAILED"), eq("TEST"), any());
        verify(repository, never()).updateStageStatus(eq(executionId), eq("TEST"), eq(StageStatus.SUCCESS), any(), any());
        verify(repository, never()).updateStageStatus(eq(executionId), eq("APPROVAL"), eq(StageStatus.WAITING), any(), any());
        verify(repository, never()).updateExecution(eq(executionId), eq("WAITING_APPROVAL"), eq("APPROVAL"), isNull());
        verify(approvalMailService, never()).notifyIfNeeded(executionId);
    }

    @Test
    void sandboxFinishedKeepsWaitingApprovalWhenNotifyThrows() {
        UUID connectorId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();
        UUID executionId = UUID.randomUUID();
        stubSandboxExecution(connectorId, versionId, executionId, qualityManifest(0.95, 0.05));
        doThrow(new RuntimeException("mail failed")).when(approvalMailService).notifyIfNeeded(executionId);

        ObjectNode payload = objectMapper.createObjectNode();
        payload.put("instanceId", "instance-1");
        payload.put("status", "finished");
        payload.put("successRatio", 0.99);
        payload.put("errorRate", 0.01);

        service.applyFact(sandboxFinished(connectorId, executionId, versionId, payload));

        verify(repository).updateExecution(eq(executionId), eq("WAITING_APPROVAL"), eq("APPROVAL"), isNull());
        verify(repository, never()).updateExecution(eq(executionId), eq("FAILED"), any(), any());
        verify(approvalMailService).notifyIfNeeded(executionId);
    }

    @Test
    void sandboxFinishedNotifiesOwnerAfterApprovalCommit() {
        UUID connectorId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();
        UUID executionId = UUID.randomUUID();
        stubSandboxExecution(connectorId, versionId, executionId, qualityManifest(0.95, 0.05));

        ObjectNode payload = objectMapper.createObjectNode();
        payload.put("instanceId", "instance-1");
        payload.put("status", "finished");
        payload.put("successRatio", 0.99);
        payload.put("errorRate", 0.01);

        TransactionSynchronizationManager.initSynchronization();
        try {
            service.applyFact(sandboxFinished(connectorId, executionId, versionId, payload));

            verify(repository).updateExecution(eq(executionId), eq("WAITING_APPROVAL"), eq("APPROVAL"), isNull());
            verify(approvalMailService, never()).notifyIfNeeded(executionId);

            for (TransactionSynchronization synchronization : TransactionSynchronizationManager.getSynchronizations()) {
                synchronization.afterCommit();
            }

            verify(approvalMailService).notifyIfNeeded(executionId);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    private void stubSandboxExecution(UUID connectorId, UUID versionId, UUID executionId, ObjectNode manifest) {
        when(repository.findExecution(executionId))
                .thenReturn(Optional.of(execution(executionId, connectorId, versionId, "RUNNING", "SANDBOX")));
        when(repository.findVersion(versionId))
                .thenReturn(Optional.of(version(connectorId, versionId, null, "SUCCESS", manifest)));
    }

    private EventEnvelope sandboxFinished(UUID connectorId, UUID executionId, UUID versionId, ObjectNode payload) {
        return new EventEnvelope(
                UUID.randomUUID().toString(),
                EventType.SANDBOX_FINISHED,
                connectorId.toString(),
                executionId.toString(),
                versionId.toString(),
                PipelineStageName.SANDBOX,
                Instant.now(),
                payload);
    }

    private ObjectNode qualityManifest(Double minSuccessRatio, Double maxErrorRate) {
        ObjectNode manifest = objectMapper.createObjectNode();
        manifest.put("apiVersion", "connector.diploma/v1");
        ObjectNode quality = manifest.putObject("spec").putObject("quality");
        if (minSuccessRatio != null) {
            quality.put("minSuccessRatio", minSuccessRatio);
        }
        if (maxErrorRate != null) {
            quality.put("maxErrorRate", maxErrorRate);
        }
        return manifest;
    }

    private ConnectorVersionRef version(UUID connectorId, UUID versionId, ObjectNode researchInput, String status) {
        ObjectNode manifest = objectMapper.createObjectNode();
        manifest.put("apiVersion", "connector.diploma/v1");
        return version(connectorId, versionId, researchInput, status, manifest);
    }

    private ConnectorVersionRef version(
            UUID connectorId, UUID versionId, ObjectNode researchInput, String status, ObjectNode manifest) {
        return new ConnectorVersionRef(
                versionId,
                connectorId,
                1,
                manifest,
                "sha256:abc",
                "s3://connectors/x",
                researchInput,
                status,
                null,
                null,
                null);
    }

    private static PipelineExecutionRow execution(
            UUID executionId, UUID connectorId, UUID versionId, String status, String stage) {
        return new PipelineExecutionRow(
                executionId, connectorId, versionId, status, stage, OffsetDateTime.now(), null);
    }
}
