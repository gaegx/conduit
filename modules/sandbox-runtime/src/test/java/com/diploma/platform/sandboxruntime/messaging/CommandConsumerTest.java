package com.diploma.platform.sandboxruntime.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.refEq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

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
            objectMapper,
            20L,
            Runnable::run);

    @Test
    void onSandboxStartWaitsForRunnerExitThenPublishesFinished() {
        EventEnvelope command = sandboxStartEnvelope();
        when(executor.start(any())).thenReturn("instance-1");
        when(executor.waitForExit(eq("instance-1"), any(Duration.class))).thenReturn(0);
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
        verify(executor).waitForExit(eq("instance-1"), any(Duration.class));
        verify(executor).readLogs("instance-1");
        verify(executor).stop("instance-1");
        verify(telemetryBridge).stop("instance-1");
        assertThat(instanceRepository.findById("instance-1")).isEmpty();
        assertThat(factPublisher.published)
                .extracting(EventEnvelope::type)
                .containsExactly(EventType.SANDBOX_STARTED, EventType.SANDBOX_PROGRESS, EventType.SANDBOX_FINISHED);
        verifyStartedFact(factPublisher.published.getFirst(), command);
        assertThat(factPublisher.published.getLast().payload().has("successRatio")).isFalse();
        assertThat(factPublisher.published.getLast().payload().has("errorRate")).isFalse();
    }

    @Test
    void onSandboxFinishedIncludesRatiosParsedFromLogsBeforeStop() {
        EventEnvelope command = sandboxStartEnvelope();
        when(executor.start(any())).thenReturn("instance-1");
        when(executor.waitForExit(eq("instance-1"), any(Duration.class))).thenReturn(0);
        when(executor.readLogs("instance-1")).thenReturn("""
                {"type":"event","eventType":"TEST"}
                {"type":"summary","requests":5,"successes":4,"errors":1,"successRatio":0.8,"errorRate":0.2}
                """);

        consumer.onMessage(command);

        InOrder order = inOrder(executor);
        order.verify(executor).waitForExit(eq("instance-1"), any(Duration.class));
        order.verify(executor).readLogs("instance-1");
        order.verify(executor).stop("instance-1");
        assertThat(factPublisher.published.getLast().type()).isEqualTo(EventType.SANDBOX_FINISHED);
        assertThat(factPublisher.published.getLast().payload().path("successRatio").asDouble()).isEqualTo(0.8);
        assertThat(factPublisher.published.getLast().payload().path("errorRate").asDouble()).isEqualTo(0.2);
        assertThat(factPublisher.published.getLast().payload().path("requests").asLong()).isEqualTo(5);
        assertThat(factPublisher.published.getLast().payload().path("successes").asLong()).isEqualTo(4);
        assertThat(factPublisher.published.getLast().payload().path("errors").asLong()).isEqualTo(1);
    }

    @Test
    void onSandboxStartReadsPayloadSecretsIntoSpec() {
        EventEnvelope command = sandboxStartEnvelope();
        ObjectNode secrets = objectMapper.createObjectNode();
        secrets.put("OPENWEATHER_API_KEY", "from-command");
        ((ObjectNode) command.payload()).set("secrets", secrets);
        when(executor.start(any())).thenReturn("instance-1");
        when(executor.waitForExit(eq("instance-1"), any(Duration.class))).thenReturn(0);

        consumer.onMessage(command);

        ArgumentCaptor<SandboxSpec> spec = ArgumentCaptor.forClass(SandboxSpec.class);
        verify(executor).start(spec.capture());
        assertThat(spec.getValue().secrets().path("OPENWEATHER_API_KEY").asText()).isEqualTo("from-command");
    }

    @Test
    void onSandboxStartPublishesFailedWhenRunnerExitsNonZero() {
        EventEnvelope command = sandboxStartEnvelope();
        when(executor.start(any())).thenReturn("instance-1");
        when(executor.waitForExit(eq("instance-1"), any(Duration.class))).thenReturn(1);

        consumer.onMessage(command);

        verify(executor).stop("instance-1");
        assertThat(factPublisher.published)
                .extracting(EventEnvelope::type)
                .containsExactly(EventType.SANDBOX_STARTED, EventType.SANDBOX_PROGRESS, EventType.SANDBOX_FAILED);
        assertThat(factPublisher.published.getLast().payload().path("error").asText())
                .contains("exited with code 1");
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
    void onDeployStopsPreviousInstanceAndStartsProduction() {
        EventEnvelope previous = command(EventType.DEPLOY, PipelineStageName.DEPLOY, "PRODUCTION");
        instanceRepository.save("instance-old", specFor(previous, "PRODUCTION"));

        EventEnvelope command = command(EventType.DEPLOY, PipelineStageName.DEPLOY, "PRODUCTION");
        when(executor.start(any())).thenReturn("instance-prod");

        consumer.onMessage(command);

        verify(telemetryBridge).stop("instance-old");
        verify(executor).stop("instance-old");
        SandboxSpec expected = specFor(command, "PRODUCTION");
        verify(executor).start(refEq(expected));
        verify(telemetryBridge).start(eq("instance-prod"), refEq(expected));
        assertThat(instanceRepository.findById("instance-old")).isEmpty();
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
    void onRollbackStopsCurrentAndStartsTargetVersion() {
        EventEnvelope running = command(EventType.DEPLOY, PipelineStageName.DEPLOY, "PRODUCTION");
        instanceRepository.save("instance-current", specFor(running, "PRODUCTION"));

        EventEnvelope rollback = command(EventType.ROLLBACK, PipelineStageName.DEPLOY, "PRODUCTION");
        when(executor.start(any())).thenReturn("instance-rollback");

        consumer.onMessage(rollback);

        verify(executor).stop("instance-current");
        verify(executor).start(refEq(specFor(rollback, "PRODUCTION")));
        verify(telemetryBridge).start(eq("instance-rollback"), refEq(specFor(rollback, "PRODUCTION")));
        assertThat(instanceRepository.findById("instance-current")).isEmpty();
        assertThat(instanceRepository.findById("instance-rollback")).isPresent();
        assertThat(factPublisher.published)
                .singleElement()
                .satisfies(fact -> {
                    assertThat(fact.type()).isEqualTo(EventType.ROLLBACK_FINISHED);
                    assertThat(fact.stage()).isEqualTo(PipelineStageName.DEPLOY);
                    assertThat(fact.payload().get("instanceId").asText()).isEqualTo("instance-rollback");
                    assertThat(fact.payload().get("status").asText()).isEqualTo("running");
                });
    }

    @Test
    void onRollbackFailurePublishesSandboxFailedForDeployStage() {
        EventEnvelope rollback = command(EventType.ROLLBACK, PipelineStageName.DEPLOY, "PRODUCTION");
        doThrow(new RuntimeException("image missing")).when(executor).start(any());

        consumer.onMessage(rollback);

        assertThat(factPublisher.published)
                .singleElement()
                .satisfies(fact -> {
                    assertThat(fact.type()).isEqualTo(EventType.SANDBOX_FAILED);
                    assertThat(fact.stage()).isEqualTo(PipelineStageName.DEPLOY);
                    assertThat(fact.payload().get("error").asText()).isEqualTo("image missing");
                });
    }

    @Test
    void onStopStopsProductionInstanceForConnector() {
        EventEnvelope deploy = command(EventType.DEPLOY, PipelineStageName.DEPLOY, "PRODUCTION");
        instanceRepository.save("instance-prod", specFor(deploy, "PRODUCTION"));

        consumer.onMessage(command(EventType.STOP, PipelineStageName.RUNNING, null));

        verify(telemetryBridge).stop("instance-prod");
        verify(executor).stop("instance-prod");
        verify(executor, never()).start(any());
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

    private SandboxSpec specFor(EventEnvelope command, String mode) {
        return new SandboxSpec(
                command.connectorId(),
                command.executionId(),
                command.versionId(),
                mode,
                command.payload().get("manifest"),
                objectMapper.createObjectNode(),
                CommandConsumer.DEFAULT_TTL,
                null,
                null);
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
