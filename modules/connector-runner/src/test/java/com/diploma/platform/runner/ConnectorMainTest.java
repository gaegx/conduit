package com.diploma.platform.runner;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.Optional;

import com.diploma.platform.connector.ConnectorStatus;
import com.diploma.platform.connector.http.ManifestHttpConnector;
import com.diploma.platform.connector.http.PollMetricsSnapshot;
import com.diploma.platform.connector.webhook.ManifestWebhookConnector;
import com.diploma.platform.connector.websocket.ManifestWebsocketConnector;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Test;

class ConnectorMainTest {

    @Test
    void resolvesPrefixedAndExactSecrets() {
        Map<String, String> env = Map.of(
                "SECRET_OPENWEATHER_API_KEY", "from-prefix",
                "OTHER", "x");

        assertThat(ConnectorMain.resolveSecret(env, "OPENWEATHER_API_KEY"))
                .isEqualTo(Optional.of("from-prefix"));
        assertThat(ConnectorMain.resolveSecret(Map.of("OPENWEATHER_API_KEY", "exact"), "OPENWEATHER_API_KEY"))
                .isEqualTo(Optional.of("exact"));
        assertThat(ConnectorMain.resolveSecret(env, "MISSING")).isEmpty();
    }

    @Test
    void sandboxSummaryJsonReportsRatiosFromPollMetrics() throws Exception {
        PollMetricsSnapshot metrics = new PollMetricsSnapshot(4, 3, 1);
        String json = ConnectorMain.sandboxSummaryJson(new ObjectMapper(), metrics);
        JsonNode node = new ObjectMapper().readTree(json);

        assertThat(node.path("type").asText()).isEqualTo("summary");
        assertThat(node.path("requests").asLong()).isEqualTo(4);
        assertThat(node.path("successes").asLong()).isEqualTo(3);
        assertThat(node.path("errors").asLong()).isEqualTo(1);
        assertThat(node.path("successRatio").asDouble()).isEqualTo(0.75);
        assertThat(node.path("errorRate").asDouble()).isEqualTo(0.25);
    }

    @Test
    void sandboxSummaryJsonUsesZeroSuccessAndFullErrorWhenNoRequests() throws Exception {
        String json = ConnectorMain.sandboxSummaryJson(new ObjectMapper(), PollMetricsSnapshot.empty());
        JsonNode node = new ObjectMapper().readTree(json);

        assertThat(node.path("requests").asLong()).isZero();
        assertThat(node.path("successRatio").asDouble()).isEqualTo(0.0);
        assertThat(node.path("errorRate").asDouble()).isEqualTo(1.0);
    }

    @Test
    void sandboxExitCodeFailsWhenConnectorFailedOrNoSuccessfulRequests() {
        PollMetricsSnapshot ok = new PollMetricsSnapshot(2, 2, 0);
        PollMetricsSnapshot none = PollMetricsSnapshot.empty();
        PollMetricsSnapshot allFailed = new PollMetricsSnapshot(3, 0, 3);

        assertThat(ConnectorMain.sandboxExitCode(ConnectorStatus.FAILED, ok)).isEqualTo(1);
        assertThat(ConnectorMain.sandboxExitCode(ConnectorStatus.RUNNING, none)).isEqualTo(1);
        assertThat(ConnectorMain.sandboxExitCode(ConnectorStatus.RUNNING, allFailed)).isEqualTo(1);
        assertThat(ConnectorMain.sandboxExitCode(ConnectorStatus.RUNNING, ok)).isEqualTo(0);
        assertThat(ConnectorMain.sandboxExitCode(ConnectorStatus.STOPPED, ok)).isEqualTo(0);
    }

    @Test
    void selectsConnectorByManifestTransport() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        assertThat(ConnectorMain.createConnector(mapper.readTree("{\"spec\":{\"transport\":\"http\"}}")))
                .isInstanceOf(ManifestHttpConnector.class);
        assertThat(ConnectorMain.createConnector(mapper.readTree("{\"spec\":{\"transport\":\"websocket\"}}")))
                .isInstanceOf(ManifestWebsocketConnector.class);
        assertThat(ConnectorMain.createConnector(mapper.readTree("{\"spec\":{\"transport\":\"webhook\"}}")))
                .isInstanceOf(ManifestWebhookConnector.class);
    }
}
