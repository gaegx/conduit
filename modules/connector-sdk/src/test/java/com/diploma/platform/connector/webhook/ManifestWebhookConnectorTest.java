package com.diploma.platform.connector.webhook;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.diploma.platform.connector.ConnectorContext;
import com.diploma.platform.connector.ConnectorEvent;
import com.diploma.platform.connector.ConnectorMode;
import com.diploma.platform.connector.ConnectorStatus;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class ManifestWebhookConnectorTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private ManifestWebhookConnector connector;

    @AfterEach
    void tearDown() {
        System.clearProperty("webhook.port");
        if (connector != null) {
            connector.stop();
        }
    }

    @Test
    void sandboxProbeAcceptsLocalDeliveryAndRecordsSuccess() throws Exception {
        System.setProperty("webhook.port", "0");
        connector = new ManifestWebhookConnector();
        List<ConnectorEvent> events = new ArrayList<>();
        connector.start(context(events, ConnectorMode.SANDBOX, "none", null));

        assertThat(connector.status()).isEqualTo(ConnectorStatus.RUNNING);
        assertThat(connector.pollMetrics().successes()).isGreaterThanOrEqualTo(1);
        assertThat(events).isNotEmpty();

        HttpResponse<String> response = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + connector.boundPort() + "/hooks/events"))
                        .timeout(Duration.ofSeconds(5))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString("{\"price\":12.5}"))
                        .build(),
                HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(202);
        assertThat(connector.pollMetrics().successes()).isGreaterThanOrEqualTo(2);
        assertThat(events.getLast().payload()).containsEntry("price", 12.5);
    }

    @Test
    void rejectsUnauthorizedWebhook() throws Exception {
        System.setProperty("webhook.port", "0");
        connector = new ManifestWebhookConnector();
        connector.start(context(new ArrayList<>(), ConnectorMode.PRODUCTION, "bearer", "hook-secret"));

        HttpResponse<String> response = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + connector.boundPort() + "/hooks/events"))
                        .timeout(Duration.ofSeconds(5))
                        .POST(HttpRequest.BodyPublishers.ofString("{\"ok\":true}"))
                        .build(),
                HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(connector.pollMetrics().errors()).isGreaterThanOrEqualTo(1);
    }

    private ConnectorContext context(
            List<ConnectorEvent> events, ConnectorMode mode, String authType, String secret) {
        ObjectNode manifest = mapper.createObjectNode();
        manifest.put("apiVersion", "connector.diploma/v1");
        ObjectNode spec = manifest.putObject("spec");
        spec.put("transport", "webhook");
        ObjectNode source = spec.putObject("source");
        source.put("path", "/hooks/events");
        ObjectNode auth = spec.putObject("auth");
        auth.put("type", authType);
        if (secret != null) {
            auth.put("secretRef", "HOOK_TOKEN");
        }
        spec.putObject("output").put("topic", "hooks.raw");
        ObjectNode map = spec.putObject("map");
        map.put("eventType", "hook");
        map.putObject("fields").put("price", "$.price");

        return new ConnectorContext() {
            @Override
            public String connectorId() {
                return "hook-1";
            }

            @Override
            public String executionId() {
                return "exec-1";
            }

            @Override
            public String versionId() {
                return "ver-1";
            }

            @Override
            public ConnectorMode mode() {
                return mode;
            }

            @Override
            public com.fasterxml.jackson.databind.JsonNode config() {
                return manifest;
            }

            @Override
            public Map<String, String> params() {
                return Map.of();
            }

            @Override
            public com.diploma.platform.connector.SecretsProvider secrets() {
                return ref -> "HOOK_TOKEN".equals(ref) ? Optional.ofNullable(secret) : Optional.empty();
            }

            @Override
            public com.diploma.platform.connector.EventEmitter events() {
                return events::add;
            }

            @Override
            public com.diploma.platform.connector.MetricEmitter metrics() {
                return new com.diploma.platform.connector.MetricEmitter() {
                    @Override
                    public void count(String name, long delta, Map<String, String> tags) {
                    }

                    @Override
                    public void gauge(String name, double value, Map<String, String> tags) {
                    }

                    @Override
                    public void timing(String name, long durationMs, Map<String, String> tags) {
                    }
                };
            }
        };
    }
}
