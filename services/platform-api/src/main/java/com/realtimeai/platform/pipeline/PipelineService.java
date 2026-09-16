package com.realtimeai.platform.pipeline;

import com.realtimeai.common.messaging.CommandTypes;
import com.realtimeai.common.messaging.EventEnvelope;
import com.realtimeai.common.messaging.FactTypes;
import com.realtimeai.platform.connector.ConnectorRepository;
import com.realtimeai.platform.messaging.CommandPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class PipelineService {

    private static final List<String> DEFAULT_STAGES = List.of(
            "AI_GENERATE",
            "VALIDATE",
            "BUILD",
            "SANDBOX",
            "TEST",
            "ANALYZE",
            "AI_REVIEW",
            "QUALITY_GATES",
            "APPROVAL",
            "DEPLOY",
            "RUNNING"
    );

    private final ConnectorRepository connectorRepository;
    private final PipelineExecutionRepository executionRepository;
    private final PipelineStageRepository stageRepository;
    private final CommandPublisher commandPublisher;
    private final PipelineSseHub sseHub;

    public PipelineService(
            ConnectorRepository connectorRepository,
            PipelineExecutionRepository executionRepository,
            PipelineStageRepository stageRepository,
            CommandPublisher commandPublisher,
            PipelineSseHub sseHub
    ) {
        this.connectorRepository = connectorRepository;
        this.executionRepository = executionRepository;
        this.stageRepository = stageRepository;
        this.commandPublisher = commandPublisher;
        this.sseHub = sseHub;
    }

    @Transactional
    public PipelineView start(UUID connectorId) {
        if (!connectorRepository.existsById(connectorId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "connector not found");
        }

        PipelineExecutionEntity execution = new PipelineExecutionEntity();
        execution.setConnectorId(connectorId);
        execution.setStatus("RUNNING");
        execution.setCurrentStage("VALIDATE");
        execution = executionRepository.save(execution);

        for (String stageName : DEFAULT_STAGES) {
            PipelineStageEntity stage = new PipelineStageEntity();
            stage.setExecutionId(execution.getId());
            stage.setName(stageName);
            stage.setStatus(initialStatus(stageName));
            if ("AI_GENERATE".equals(stageName) || "VALIDATE".equals(stageName)) {
                stage.setStartedAt(Instant.now());
                stage.setFinishedAt(Instant.now());
                stage.setDurationMs(0L);
                stage.setResultJson("{\"mvp\":\"ready-manifest\"}");
            }
            stageRepository.save(stage);
        }

        execution.setCurrentStage("BUILD");
        executionRepository.save(execution);

        EventEnvelope command = EventEnvelope.of(
                CommandTypes.SANDBOX_START,
                connectorId.toString(),
                execution.getId().toString(),
                null,
                "SANDBOX",
                Map.of("mode", "SANDBOX")
        );
        commandPublisher.publish(command);

        return getByConnector(connectorId);
    }

    @Transactional(readOnly = true)
    public PipelineView getByConnector(UUID connectorId) {
        PipelineExecutionEntity execution = executionRepository
                .findFirstByConnectorIdOrderByCreatedAtDesc(connectorId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "pipeline not found"));

        List<StageView> stages = stageRepository.findByExecutionIdOrderByNameAsc(execution.getId()).stream()
                .sorted(java.util.Comparator.comparingInt(s -> DEFAULT_STAGES.indexOf(s.getName())))
                .map(s -> new StageView(
                        s.getName(),
                        s.getStatus(),
                        s.getStartedAt(),
                        s.getFinishedAt(),
                        s.getDurationMs(),
                        s.getErrorSummary(),
                        s.getResultJson()
                ))
                .toList();

        return new PipelineView(
                execution.getId().toString(),
                execution.getConnectorId().toString(),
                execution.getStatus(),
                execution.getCurrentStage(),
                execution.getCreatedAt(),
                execution.getFinishedAt(),
                stages
        );
    }

    /**
     * Runtime facts update Postgres (pipeline SoT) and push SSE. MVP stub mapping.
     */
    @Transactional
    public void applyFact(EventEnvelope fact) {
        if (fact.executionId() == null || fact.executionId().isBlank()) {
            return;
        }
        UUID executionId = UUID.fromString(fact.executionId());
        PipelineExecutionEntity execution = executionRepository.findById(executionId).orElse(null);
        if (execution == null) {
            return;
        }

        Instant now = Instant.now();
        switch (fact.type()) {
            case FactTypes.SANDBOX_STARTED -> {
                markStage(executionId, "BUILD", "RUNNING", now, null, null);
                markStage(executionId, "SANDBOX", "RUNNING", now, null, null);
                execution.setCurrentStage("SANDBOX");
                executionRepository.save(execution);
                emit(executionId, "stage.updated", "SANDBOX", "RUNNING");
            }
            case FactTypes.SANDBOX_FINISHED -> {
                markStage(executionId, "BUILD", "SUCCESS", null, now, fact.payload());
                markStage(executionId, "SANDBOX", "SUCCESS", null, now, fact.payload());
                markStage(executionId, "TEST", "SUCCESS", now, now, Map.of("mvp", "stub-pass"));
                markStage(executionId, "ANALYZE", "SUCCESS", now, now, Map.of("mvp", "stub"));
                markStage(executionId, "AI_REVIEW", "SKIPPED", now, now, null);
                markStage(executionId, "QUALITY_GATES", "SUCCESS", now, now, Map.of("mvp", "pass"));
                markStage(executionId, "APPROVAL", "PENDING", now, null, null);
                execution.setCurrentStage("APPROVAL");
                execution.setStatus("WAITING_APPROVAL");
                executionRepository.save(execution);
                emit(executionId, "stage.updated", "APPROVAL", "PENDING");
                emit(executionId, "execution.waiting_approval", "APPROVAL", "PENDING");
            }
            case FactTypes.SANDBOX_FAILED -> {
                markStage(executionId, "SANDBOX", "FAILED", null, now, fact.payload());
                execution.setCurrentStage("SANDBOX");
                execution.setStatus("FAILED");
                execution.setFinishedAt(now);
                executionRepository.save(execution);
                emit(executionId, "stage.updated", "SANDBOX", "FAILED");
                emit(executionId, "execution.finished", "SANDBOX", "FAILED");
            }
            case FactTypes.SANDBOX_PROGRESS -> emit(executionId, "log.append", "SANDBOX", "RUNNING");
            default -> {
            }
        }
    }

    private void markStage(
            UUID executionId,
            String name,
            String status,
            Instant startedAt,
            Instant finishedAt,
            Map<String, Object> result
    ) {
        stageRepository.findByExecutionIdAndName(executionId, name).ifPresent(stage -> {
            stage.setStatus(status);
            if (startedAt != null && stage.getStartedAt() == null) {
                stage.setStartedAt(startedAt);
            }
            if (finishedAt != null) {
                stage.setFinishedAt(finishedAt);
                if (stage.getStartedAt() != null) {
                    stage.setDurationMs(finishedAt.toEpochMilli() - stage.getStartedAt().toEpochMilli());
                }
            }
            if (result != null) {
                stage.setResultJson(result.toString());
            }
            stageRepository.save(stage);
        });
    }

    private void emit(UUID executionId, String eventName, String stage, String status) {
        String json = "{\"executionId\":\"" + executionId + "\",\"stage\":\"" + stage
                + "\",\"status\":\"" + status + "\"}";
        sseHub.publish(executionId, eventName, json);
    }

    private static String initialStatus(String stageName) {
        return switch (stageName) {
            case "AI_GENERATE", "VALIDATE" -> "SUCCESS";
            case "BUILD" -> "PENDING";
            default -> "PENDING";
        };
    }
}
