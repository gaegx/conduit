package com.diploma.platform.sandboxruntime.telemetry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import com.diploma.platform.events.EventEnvelope;
import com.diploma.platform.events.EventType;
import com.diploma.platform.events.PipelineStageName;
import com.diploma.platform.sandboxruntime.docker.SandboxSpec;
import com.diploma.platform.sandboxruntime.messaging.FactPublisher;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.dockerjava.api.DockerClient;

import org.junit.jupiter.api.Test;

class ConnectorLogTelemetryBridgeTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final CapturingPublisher publisher = new CapturingPublisher();
    private final ConnectorLogTelemetryBridge bridge = new ConnectorLogTelemetryBridge(
            mock(DockerClient.class),
            publisher,
            objectMapper);

    @Test
    void parserAcceptsRunnerLines() {
        ConnectorLogLineParser parser = new ConnectorLogLineParser(objectMapper);
        assertThat(parser.parse("{\"type\":\"event\",\"eventType\":\"ECHO_MESSAGE\",\"topic\":\"t\",\"payload\":{}}"))
                .isPresent();
        assertThat(parser.parse("not-json")).isEmpty();
        assertThat(parser.parse("{\"type\":\"other\"}")).isEmpty();
    }

    @Test
    void handleLinePublishesTelemetryEventAndMetric() {
        SandboxSpec spec = new SandboxSpec(
                "c1", "e1", "v1", "SANDBOX",
                objectMapper.createObjectNode(),
                objectMapper.createObjectNode(),
                Duration.ofMinutes(1),
                null,
                null);

        bridge.handleLine(spec,
                "{\"type\":\"event\",\"eventType\":\"ECHO_MESSAGE\",\"topic\":\"connectors.echo\",\"payload\":{\"message\":\"hi\"},\"metadata\":{\"httpStatus\":\"200\"}}");
        bridge.handleLine(spec,
                "{\"type\":\"metric\",\"kind\":\"timing\",\"name\":\"connector.latency_ms\",\"value\":12,\"tags\":{}}");
        bridge.handleLine(spec, "noise");

        assertThat(publisher.published).hasSize(2);
        assertThat(publisher.published.get(0).type()).isEqualTo(EventType.TELEMETRY_EVENT);
        assertThat(publisher.published.get(0).stage()).isEqualTo(PipelineStageName.SANDBOX);
        assertThat(publisher.published.get(0).payload().path("eventType").asText()).isEqualTo("ECHO_MESSAGE");
        assertThat(publisher.published.get(1).type()).isEqualTo(EventType.TELEMETRY_METRIC);
        assertThat(publisher.published.get(1).payload().path("name").asText()).isEqualTo("connector.latency_ms");
    }

    @Test
    void productionModeUsesRunningStage() {
        SandboxSpec spec = new SandboxSpec(
                "c1", "e1", "v1", "PRODUCTION",
                objectMapper.createObjectNode(),
                objectMapper.createObjectNode(),
                Duration.ofMinutes(1),
                null,
                null);

        bridge.handleLine(spec, "{\"type\":\"status\",\"status\":\"STOPPED\"}");

        assertThat(publisher.published).singleElement().satisfies(fact -> {
            assertThat(fact.type()).isEqualTo(EventType.SANDBOX_PROGRESS);
            assertThat(fact.stage()).isEqualTo(PipelineStageName.RUNNING);
        });
    }

    private static final class CapturingPublisher implements FactPublisher {
        private final List<EventEnvelope> published = new ArrayList<>();

        @Override
        public void publish(EventEnvelope envelope) {
            published.add(envelope);
        }
    }
}
