package com.diploma.platform.sandboxruntime.messaging;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import com.diploma.platform.events.EventEnvelope;
import com.diploma.platform.events.EventType;
import com.diploma.platform.events.PipelineStageName;
import com.diploma.platform.sandboxruntime.docker.SandboxExecutor;
import com.diploma.platform.sandboxruntime.docker.SandboxSpec;
import com.diploma.platform.sandboxruntime.instance.InstanceRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.springframework.stereotype.Component;

@Component
public class CommandConsumer {

    public static final Duration DEFAULT_TTL = Duration.ofMinutes(30);

    private final SandboxExecutor executor;
    private final FactPublisher factPublisher;
    private final InstanceRepository instanceRepository;
    private final ObjectMapper objectMapper;

    public CommandConsumer(
            SandboxExecutor executor,
            FactPublisher factPublisher,
            InstanceRepository instanceRepository,
            ObjectMapper objectMapper) {
        this.executor = executor;
        this.factPublisher = factPublisher;
        this.instanceRepository = instanceRepository;
        this.objectMapper = objectMapper;
    }

    public void onMessage(EventEnvelope command) {
        switch (command.type()) {
            case SANDBOX_START -> handleSandboxStart(command);
            case DEPLOY -> handleDeploy(command);
            case ROLLBACK -> publish(command, EventType.ROLLBACK_FINISHED, payload("rollback", "running"),
                    PipelineStageName.DEPLOY);
            case STOP -> handleStop(command);
            default -> {
            }
        }
    }

    private void handleSandboxStart(EventEnvelope command) {
        SandboxSpec spec = toSpec(command);
        try {
            String instanceId = executor.start(spec);
            instanceRepository.save(instanceId, spec);
            publish(command, EventType.SANDBOX_STARTED, payload(instanceId, "started"), PipelineStageName.SANDBOX);
            publish(command, EventType.SANDBOX_PROGRESS, payload(instanceId, "running"), PipelineStageName.SANDBOX);
            publish(command, EventType.SANDBOX_FINISHED, payload(instanceId, "finished"), PipelineStageName.SANDBOX);
        } catch (RuntimeException e) {
            publish(command, EventType.SANDBOX_FAILED, failurePayload(e), PipelineStageName.SANDBOX);
        }
    }

    private void handleDeploy(EventEnvelope command) {
        SandboxSpec spec = toSpec(command);
        try {
            String instanceId = executor.start(spec);
            instanceRepository.save(instanceId, spec);
            publish(command, EventType.DEPLOY_FINISHED, payload(instanceId, "running"), PipelineStageName.DEPLOY);
        } catch (RuntimeException e) {
            publish(command, EventType.SANDBOX_FAILED, failurePayload(e), PipelineStageName.DEPLOY);
        }
    }

    private void handleStop(EventEnvelope command) {
        instanceRepository.findByConnectorId(command.connectorId()).ifPresent(instance -> {
            executor.stop(instance.instanceId());
            instanceRepository.remove(instance.instanceId());
        });
    }

    private SandboxSpec toSpec(EventEnvelope command) {
        String mode = command.payload().path("mode").asText("SANDBOX");
        return new SandboxSpec(
                command.connectorId(),
                command.executionId(),
                command.versionId(),
                mode,
                command.payload().get("manifest"),
                DEFAULT_TTL);
    }

    private ObjectNode payload(String instanceId, String status) {
        ObjectNode payload = objectMapper.createObjectNode();
        payload.put("instanceId", instanceId);
        payload.put("status", status);
        return payload;
    }

    private ObjectNode failurePayload(RuntimeException e) {
        ObjectNode payload = objectMapper.createObjectNode();
        payload.put("status", "failed");
        payload.put("error", e.getMessage());
        return payload;
    }

    private void publish(EventEnvelope command, EventType type, ObjectNode payload, PipelineStageName stage) {
        factPublisher.publish(new EventEnvelope(
                UUID.randomUUID().toString(),
                type,
                command.connectorId(),
                command.executionId(),
                command.versionId(),
                stage,
                Instant.now(),
                payload));
    }
}
