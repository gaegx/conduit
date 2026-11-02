package com.diploma.platform.sandboxruntime.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.refEq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.diploma.platform.events.EventEnvelope;
import com.diploma.platform.events.EventType;
import com.diploma.platform.events.PipelineStageName;
import com.diploma.platform.sandboxruntime.artifact.LocalArtifactStore;
import com.diploma.platform.sandboxruntime.artifact.TrustedManifestResolver;
import com.diploma.platform.sandboxruntime.docker.SandboxExecutor;
import com.diploma.platform.sandboxruntime.docker.SandboxSpec;
import com.diploma.platform.sandboxruntime.instance.InstanceRepository;
import com.diploma.platform.sandboxruntime.telemetry.ConnectorLogTelemetryBridge;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.junit.jupiter.api.Test;

class CommandConsumerTest {

    private final SandboxExecutor executor = mock(SandboxExecutor.class);
    private final CapturingFactPublisher factPublisher = new CapturingFactPublisher();
    private final InstanceRepository instanceRepository = new InstanceRepository();
    private final ConnectorLogTelemetryBridge telemetryBridge = mock(ConnectorLogTelemetryBridge.class);
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final TrustedManifestResolver manifestResolver =
            new TrustedManifestResolver(new LocalArtifactStore(), objectMapper);
    private final CommandConsumer consumer = new CommandConsumer(
            executor,
            factPublisher,
            instanceRepository,
            telemetryBridge,
            manifestResolver,
            objectMapper);

    @Test
    void onSandboxStartCallsExecutorAndPublishesStarted() {
        EventEnvelope command = sandboxStartEnvelope();
        when(executor.start(any())).thenReturn("instance-1");
        var expectedSpec = new SandboxSpec(
                command.connectorId(),
                command.executionId(),
                command.versionId(),
                "SANDBOX",
                command.payload().get("manifest"),
                objectMapper.createObjectNode(),
                CommandConsumer.DEFAULT_TTL,
                null,
                null);

        consumer.onMessage(command);

        verify(executor).start(refEq(expectedSpec));
        verify(telemetryBridge).start(eq("instance-1"), refEq(expectedSpec));
        assertThat(factPublisher.published)
                .extracting(EventEnvelope::type)
                .containsExactly(EventType.SANDBOX_STARTED, EventType.SANDBOX_PROGRESS, EventType.SANDBOX_FINISHED);
        verifyStartedFact(factPublisher.published.getFirst(), command);
    }

    @Test
    void onSandboxStartFailurePublishesFailedWithoutRethrowing() {
        EventEnvelope command = sandboxStartEnvelope();
        doThrow(new RuntimeException("docker unavailable")).when(executor).start(any());

        consumer.onMessage(command);

        verify(executor).start(any());
        verifyNoMoreInteractions(telemetryBridge);
        assertThat(factPublisher.published)
                .singleElement()
                .satisfies(fact -> {
                    assertThat(fact.type()).isEqualTo(EventType.SANDBOX_FAILED);
                    assertThat(fact.connectorId()).isEqualTo(command.connectorId());
                    assertThat(fact.payload().get("status").asText()).isEqualTo("failed");
                    assertThat(fact.payload().get("error").asText()).isEqualTo("docker unavailable");
                });
    }

    @Test
    void onNonSandboxStartDoesNothing() {
        EventEnvelope command = new EventEnvelope(
                UUID.randomUUID().toString(),
                EventType.TESTS_RUN,
                UUID.randomUUID().toString(),
                UUID.randomUUID().toString(),
                UUID.randomUUID().toString(),
                PipelineStageName.TEST,
                Instant.now(),
                objectMapper.createObjectNode());

        consumer.onMessage(command);

        verifyNoMoreInteractions(executor);
        verifyNoMoreInteractions(telemetryBridge);
        assertThat(factPublisher.published).isEmpty();
    }

    @Test
    void onDeployStartsProductionAndPublishesDeployFinished() {
        EventEnvelope command = command(EventType.DEPLOY, PipelineStageName.DEPLOY, "PRODUCTION");
        when(executor.start(any())).thenReturn("instance-prod");

        consumer.onMessage(command);

        SandboxSpec expected = new SandboxSpec(
                command.connectorId(),
                command.executionId(),
                command.versionId(),
                "PRODUCTION",
                command.payload().get("manifest"),
                objectMapper.createObjectNode(),
                CommandConsumer.DEFAULT_TTL,
                null,
                null);
        verify(executor).start(refEq(expected));
        verify(telemetryBridge).start(eq("instance-prod"), refEq(expected));
        assertThat(instanceRepository.findById("instance-prod")).isPresent();
        assertThat(factPublisher.published)
                .singleElement()
                .satisfies(fact -> {
                    assertThat(fact.type()).isEqualTo(EventType.DEPLOY_FINISHED);
                    assertThat(fact.stage()).isEqualTo(PipelineStageName.DEPLOY);
                    assertThat(fact.payload().get("instanceId").asText()).isEqualTo("instance-prod");
                    assertThat(fact.payload().get("status").asText()).isEqualTo("running");
                });
    }

    @Test
    void onRollbackPublishesRollbackFinished() {
        EventEnvelope command = command(EventType.ROLLBACK, PipelineStageName.DEPLOY, "PRODUCTION");

        consumer.onMessage(command);

        verifyNoMoreInteractions(executor);
        assertThat(factPublisher.published)
                .singleElement()
                .satisfies(fact -> {
                    assertThat(fact.type()).isEqualTo(EventType.ROLLBACK_FINISHED);
                    assertThat(fact.stage()).isEqualTo(PipelineStageName.DEPLOY);
                    assertThat(fact.payload().get("status").asText()).isEqualTo("running");
                });
    }

    @Test
    void onStopStopsProductionInstanceForConnector() {
        EventEnvelope deploy = command(EventType.DEPLOY, PipelineStageName.DEPLOY, "PRODUCTION");
        SandboxSpec spec = new SandboxSpec(
                deploy.connectorId(),
                deploy.executionId(),
                deploy.versionId(),
                "PRODUCTION",
                deploy.payload().get("manifest"),
                objectMapper.createObjectNode(),
                CommandConsumer.DEFAULT_TTL,
                null,
                null);
        instanceRepository.save("instance-prod", spec);

        consumer.onMessage(command(EventType.STOP, PipelineStageName.RUNNING, null));

        verify(telemetryBridge).stop("instance-prod");
        verify(executor).stop("instance-prod");
        assertThat(instanceRepository.findById("instance-prod")).isEmpty();
        assertThat(factPublisher.published).isEmpty();
    }

    private EventEnvelope sandboxStartEnvelope() {
        ObjectNode manifest = objectMapper.createObjectNode();
        manifest.put("name", "echo");

        ObjectNode payload = objectMapper.createObjectNode();
        payload.put("mode", "SANDBOX");
        payload.put("connectorId", "connector-1");
        payload.put("executionId", "execution-1");
        payload.put("versionId", "version-1");
        payload.set("manifest", manifest);

        return new EventEnvelope(
                UUID.randomUUID().toString(),
                EventType.SANDBOX_START,
                "connector-1",
                "execution-1",
                "version-1",
                PipelineStageName.SANDBOX,
                Instant.now(),
                payload);
    }

    private EventEnvelope command(EventType type, PipelineStageName stage, String mode) {
        ObjectNode manifest = objectMapper.createObjectNode();
        manifest.put("name", "echo");

        ObjectNode payload = objectMapper.createObjectNode();
        payload.put("connectorId", "connector-1");
        payload.put("executionId", "execution-1");
        payload.put("versionId", "version-1");
        if (mode != null) {
            payload.put("mode", mode);
            payload.set("manifest", manifest);
        }

        return new EventEnvelope(
                UUID.randomUUID().toString(),
                type,
                "connector-1",
                "execution-1",
                "version-1",
                stage,
                Instant.now(),
                payload);
    }

    private void verifyStartedFact(EventEnvelope fact, EventEnvelope command) {
        assertThat(fact.type()).isEqualTo(EventType.SANDBOX_STARTED);
        assertThat(fact.connectorId()).isEqualTo(command.connectorId());
        assertThat(fact.executionId()).isEqualTo(command.executionId());
        assertThat(fact.versionId()).isEqualTo(command.versionId());
        assertThat(fact.stage()).isEqualTo(PipelineStageName.SANDBOX);
        assertThat(fact.payload().get("instanceId").asText()).isEqualTo("instance-1");
    }

    private static final class CapturingFactPublisher implements FactPublisher {

        private final List<EventEnvelope> published = new ArrayList<>();

        @Override
        public void publish(EventEnvelope envelope) {
            published.add(envelope);
        }
    }
}
