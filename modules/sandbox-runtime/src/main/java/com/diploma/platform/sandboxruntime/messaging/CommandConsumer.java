package com.diploma.platform.sandboxruntime.messaging;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

import com.diploma.platform.events.EventEnvelope;
import com.diploma.platform.events.EventType;
import com.diploma.platform.events.PipelineStageName;
import com.diploma.platform.sandboxruntime.artifact.TrustedManifestResolver;
import com.diploma.platform.sandboxruntime.docker.SandboxExecutor;
import com.diploma.platform.sandboxruntime.docker.SandboxSpec;
import com.diploma.platform.sandboxruntime.instance.InstanceRepository;
import com.diploma.platform.sandboxruntime.instance.InstanceRepository.SandboxInstance;
import com.diploma.platform.sandboxruntime.telemetry.ConnectorLogTelemetryBridge;
import com.diploma.platform.sandboxruntime.telemetry.SandboxRunSummary;
import com.diploma.platform.sandboxruntime.telemetry.SandboxSummaryLogParser;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class CommandConsumer {

    public static final Duration DEFAULT_TTL = Duration.ofMinutes(30);
    private static final Duration SANDBOX_WAIT_BUFFER = Duration.ofSeconds(15);

    private final SandboxExecutor executor;
    private final FactPublisher factPublisher;
    private final InstanceRepository instanceRepository;
    private final ConnectorLogTelemetryBridge telemetryBridge;
    private final TrustedManifestResolver manifestResolver;
    private final ObjectMapper objectMapper;
    private final SandboxSummaryLogParser summaryLogParser;
    private final long sandboxDurationSec;
    private final Executor sandboxWatcher;

    @Autowired
    public CommandConsumer(
            SandboxExecutor executor,
            FactPublisher factPublisher,
            InstanceRepository instanceRepository,
            ConnectorLogTelemetryBridge telemetryBridge,
            TrustedManifestResolver manifestResolver,
            ObjectMapper objectMapper,
            @Value("${sandbox-runtime.docker.sandbox-duration-sec:20}") long sandboxDurationSec) {
        this(
                executor,
                factPublisher,
                instanceRepository,
                telemetryBridge,
                manifestResolver,
                objectMapper,
                sandboxDurationSec,
                Executors.newCachedThreadPool(r -> {
                    Thread thread = new Thread(r, "sandbox-watch");
                    thread.setDaemon(true);
                    return thread;
                }));
    }

    CommandConsumer(
            SandboxExecutor executor,
            FactPublisher factPublisher,
            InstanceRepository instanceRepository,
            ConnectorLogTelemetryBridge telemetryBridge,
            TrustedManifestResolver manifestResolver,
            ObjectMapper objectMapper,
            long sandboxDurationSec,
            Executor sandboxWatcher) {
        this.executor = executor;
        this.factPublisher = factPublisher;
        this.instanceRepository = instanceRepository;
        this.telemetryBridge = telemetryBridge;
        this.manifestResolver = manifestResolver;
        this.objectMapper = objectMapper;
        this.summaryLogParser = new SandboxSummaryLogParser(objectMapper);
        this.sandboxDurationSec = sandboxDurationSec;
        this.sandboxWatcher = sandboxWatcher;
    }

    public void onMessage(EventEnvelope command) {
        switch (command.type()) {
            case SANDBOX_START -> handleSandboxStart(command);
            case DEPLOY -> handleProductionStart(command, EventType.DEPLOY_FINISHED);
            case ROLLBACK -> handleProductionStart(command, EventType.ROLLBACK_FINISHED);
            case STOP -> handleStop(command);
            default -> {
            }
        }
    }

    private void handleSandboxStart(EventEnvelope command) {
        try {
            SandboxSpec spec = toSpec(command);
            String instanceId = executor.start(spec);
            instanceRepository.save(instanceId, spec);
            telemetryBridge.start(instanceId, spec);
            publish(command, EventType.SANDBOX_STARTED, payload(instanceId, "started"), PipelineStageName.SANDBOX);
            publish(command, EventType.SANDBOX_PROGRESS, payload(instanceId, "running"), PipelineStageName.SANDBOX);
            sandboxWatcher.execute(() -> completeSandbox(command, instanceId));
        } catch (RuntimeException e) {
            publish(command, EventType.SANDBOX_FAILED, failurePayload(e), PipelineStageName.SANDBOX);
        }
    }

    private void completeSandbox(EventEnvelope command, String instanceId) {
        Duration timeout = Duration.ofSeconds(Math.max(1L, sandboxDurationSec)).plus(SANDBOX_WAIT_BUFFER);
        try {
            int exitCode = executor.waitForExit(instanceId, timeout);
            SandboxRunSummary summary = readSandboxSummary(instanceId);
            String runnerError = exitCode == 0 ? null : lastRunnerError(instanceId);
            stopInstance(instanceId);
            if (exitCode == 0) {
                ObjectNode finished = payload(instanceId, "finished");
                attachSummary(finished, summary);
                publish(command, EventType.SANDBOX_FINISHED, finished, PipelineStageName.SANDBOX);
            } else {
                ObjectNode payload = objectMapper.createObjectNode();
                payload.put("status", "failed");
                payload.put("instanceId", instanceId);
                String error = "Sandbox runner exited with code " + exitCode;
                if (runnerError != null) {
                    error = error + ": " + runnerError;
                }
                payload.put("error", error);
                publish(command, EventType.SANDBOX_FAILED, payload, PipelineStageName.SANDBOX);
            }
        } catch (RuntimeException e) {
            try {
                stopInstance(instanceId);
            } catch (RuntimeException ignored) {
                // best-effort cleanup after wait failure
            }
            publish(command, EventType.SANDBOX_FAILED, failurePayload(e), PipelineStageName.SANDBOX);
        }
    }

    private void handleProductionStart(EventEnvelope command, EventType finishedType) {
        try {
            stopConnectorInstances(command.connectorId());
            SandboxSpec spec = toSpec(command);
            String instanceId = executor.start(spec);
            instanceRepository.save(instanceId, spec);
            telemetryBridge.start(instanceId, spec);
            publish(command, finishedType, payload(instanceId, "running"), PipelineStageName.DEPLOY);
        } catch (RuntimeException e) {
            publish(command, EventType.SANDBOX_FAILED, failurePayload(e), PipelineStageName.DEPLOY);
        }
    }

    private void handleStop(EventEnvelope command) {
        stopConnectorInstances(command.connectorId());
    }

    private void stopConnectorInstances(String connectorId) {
        for (SandboxInstance instance : instanceRepository.findAllByConnectorId(connectorId)) {
            stopInstance(instance.instanceId());
        }
    }

    private void stopInstance(String instanceId) {
        telemetryBridge.stop(instanceId);
        try {
            executor.stop(instanceId);
        } finally {
            instanceRepository.remove(instanceId);
        }
    }

    private SandboxSpec toSpec(EventEnvelope command) {
        String mode = command.payload().path("mode").asText("SANDBOX");
        JsonNode params = command.payload().path("params");
        if (params.isMissingNode() || params.isNull()) {
            params = objectMapper.createObjectNode();
        }
        String contentDigest = textOrNull(command.payload(), "contentDigest");
        String artifactUri = textOrNull(command.payload(), "artifactUri");
        JsonNode manifest = manifestResolver.resolve(
                command.payload().get("manifest"),
                contentDigest,
                artifactUri);
        JsonNode secrets = command.payload().path("secrets");
        if (secrets.isMissingNode() || secrets.isNull() || !secrets.isObject()) {
            secrets = objectMapper.createObjectNode();
        }
        return new SandboxSpec(
                command.connectorId(),
                command.executionId(),
                command.versionId(),
                mode,
                manifest,
                params,
                DEFAULT_TTL,
                contentDigest,
                artifactUri,
                secrets);
    }

    private static String textOrNull(JsonNode payload, String field) {
        JsonNode node = payload.get(field);
        if (node == null || node.isNull() || !node.isValueNode()) {
            return null;
        }
        String value = node.asText();
        return value == null || value.isBlank() ? null : value;
    }

    private String lastRunnerError(String instanceId) {
        try {
            String logs = executor.readLogs(instanceId);
            if (logs == null || logs.isBlank()) {
                return null;
            }
            String[] lines = logs.split("\\R");
            for (int i = lines.length - 1; i >= 0; i--) {
                String line = lines[i].trim();
                if (line.startsWith("Missing param:")
                        || line.startsWith("Missing secret:")
                        || line.startsWith("Upstream returned")
                        || line.startsWith("HTTP call failed")
                        || line.startsWith("Upstream rate limited")
                        || line.startsWith("Poll failed:")) {
                    return line.length() > 240 ? line.substring(0, 240) : line;
                }
            }
            return null;
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private SandboxRunSummary readSandboxSummary(String instanceId) {
        try {
            return summaryLogParser.parse(executor.readLogs(instanceId)).orElse(null);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static void attachSummary(ObjectNode payload, SandboxRunSummary summary) {
        if (summary == null) {
            return;
        }
        payload.put("requests", summary.requests());
        payload.put("successes", summary.successes());
        payload.put("errors", summary.errors());
        payload.put("successRatio", summary.successRatio());
        payload.put("errorRate", summary.errorRate());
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
