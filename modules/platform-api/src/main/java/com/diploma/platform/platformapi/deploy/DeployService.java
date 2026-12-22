package com.diploma.platform.platformapi.deploy;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;

import com.diploma.platform.events.EventEnvelope;
import com.diploma.platform.events.EventType;
import com.diploma.platform.events.PipelineStageName;
import com.diploma.platform.platformapi.messaging.CommandPublisher;
import com.diploma.platform.platformapi.pipeline.PipelineExecutionRepository;
import com.diploma.platform.platformapi.pipeline.PipelineExecutionRepository.ConnectorVersionRef;
import com.diploma.platform.platformapi.pipeline.PipelineExecutionRepository.PipelineExecutionRow;
import com.diploma.platform.platformapi.pipeline.PipelineSseHub;
import com.diploma.platform.platformapi.pipeline.StageStatus;
import com.diploma.platform.platformapi.secret.SecretService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class DeployService {

    private static final String EXECUTION_RUNNING = "RUNNING";
    private static final String EXECUTION_SUCCESS = "SUCCESS";
    private static final String EXECUTION_WAITING_APPROVAL = "WAITING_APPROVAL";

    private final PipelineExecutionRepository repository;
    private final CommandPublisher commandPublisher;
    private final PipelineSseHub sseHub;
    private final ObjectMapper objectMapper;
    private final SecretService secretService;

    DeployService(PipelineExecutionRepository repository, CommandPublisher commandPublisher, PipelineSseHub sseHub,
            ObjectMapper objectMapper, SecretService secretService) {
        this.repository = repository;
        this.commandPublisher = commandPublisher;
        this.sseHub = sseHub;
        this.objectMapper = objectMapper;
        this.secretService = secretService;
    }

    @Transactional
    public void approve(UUID connectorId, UUID executionId) {
        PipelineExecutionRow execution = repository.findExecution(executionId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Pipeline execution not found"));
        if (!execution.connectorId().equals(connectorId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Pipeline execution not found");
        }
        if (!EXECUTION_WAITING_APPROVAL.equals(execution.status())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Pipeline execution is not waiting for approval");
        }

        ConnectorVersionRef version = repository.findVersion(execution.versionId()).orElseThrow();
        OffsetDateTime now = OffsetDateTime.now();
        updateStage(executionId, "APPROVAL", StageStatus.SUCCESS, now);
        updateStage(executionId, "DEPLOY", StageStatus.RUNNING, now);
        repository.updateExecution(executionId, EXECUTION_RUNNING, "DEPLOY", null);
        commandPublisher.publish(command(EventType.DEPLOY, connectorId, executionId, version, PipelineStageName.DEPLOY));
    }

    @Transactional
    public void rollback(UUID connectorId, UUID versionId) {
        ConnectorVersionRef version = repository.findVersion(versionId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Connector version not found"));
        if (!version.connectorId().equals(connectorId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Connector version not found");
        }
        if (version.contentDigest() != null && version.contentDigest().startsWith("sha256:pending")) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Cannot rollback to a research draft without a verified manifest");
        }

        commandPublisher.publish(command(EventType.ROLLBACK, connectorId, UUID.randomUUID(), version,
                PipelineStageName.DEPLOY));
    }

    @Transactional
    public void stop(UUID connectorId) {
        ConnectorVersionRef version = repository.findLatestVersion(connectorId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Connector not found"));
        commandPublisher.publish(command(EventType.STOP, connectorId, UUID.randomUUID(), version,
                PipelineStageName.RUNNING));
    }

    @Transactional
    public void applyFact(EventEnvelope fact) {
        UUID connectorId = UUID.fromString(fact.connectorId());
        UUID versionId = UUID.fromString(fact.versionId());
        repository.activateDeployment(connectorId, versionId);

        if (fact.type() == EventType.DEPLOY_FINISHED) {
            UUID executionId = UUID.fromString(fact.executionId());
            OffsetDateTime now = OffsetDateTime.now();
            updateStage(executionId, "DEPLOY", StageStatus.SUCCESS, now);
            updateStage(executionId, "RUNNING", StageStatus.SUCCESS, now);
            repository.updateExecution(executionId, EXECUTION_SUCCESS, "RUNNING", now);
            sseHub.emit(executionId, "execution.finished",
                    new PipelineExecutionFinishedEvent(executionId, EXECUTION_SUCCESS));
        }
    }

    private void updateStage(UUID executionId, String stage, StageStatus status, OffsetDateTime now) {
        repository.updateStageStatus(executionId, stage, status, startedAt(status, now), finishedAt(status, now));
        sseHub.emit(executionId, "stage.updated", new PipelineStageEvent(stage, status.name()));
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

    private EventEnvelope command(EventType type, UUID connectorId, UUID executionId, ConnectorVersionRef version,
            PipelineStageName stage) {
        ObjectNode payload = objectMapper.createObjectNode();
        payload.put("connectorId", connectorId.toString());
        payload.put("executionId", executionId.toString());
        payload.put("versionId", version.versionId().toString());
        if (type == EventType.DEPLOY || type == EventType.ROLLBACK) {
            payload.put("mode", "PRODUCTION");
            payload.set("manifest", version.manifest());
            if (version.researchInput() != null && version.researchInput().path("paramsHints").isObject()) {
                payload.set("params", version.researchInput().get("paramsHints"));
            }
            ObjectNode secrets = objectMapper.createObjectNode();
            for (Map.Entry<String, String> entry : secretService.valuesFor(connectorId).entrySet()) {
                secrets.put(entry.getKey(), entry.getValue());
            }
            payload.set("secrets", secrets);
        }
        if (version.contentDigest() != null) {
            payload.put("contentDigest", version.contentDigest());
        }
        if (version.artifactUri() != null) {
            payload.put("artifactUri", version.artifactUri());
        }

        return new EventEnvelope(
                UUID.randomUUID().toString(),
                type,
                connectorId.toString(),
                executionId.toString(),
                version.versionId().toString(),
                stage,
                Instant.now(),
                payload);
    }

    private record PipelineStageEvent(String name, String status) {
    }

    private record PipelineExecutionFinishedEvent(UUID executionId, String status) {
    }
}
