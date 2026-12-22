package com.diploma.platform.connector.http;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import com.diploma.platform.connector.ConnectorContext;
import com.diploma.platform.connector.ConnectorEvent;
import com.diploma.platform.connector.ConnectorMode;
import com.diploma.platform.connector.ConnectorStatus;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpServer;

import org.junit.jupiter.api.Test;

class ManifestHttpConnectorTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void parsesDurations() {
        assertThat(ManifestHttpConnector.parseDuration("60s")).isEqualTo(Duration.ofSeconds(60));
        assertThat(ManifestHttpConnector.parseDuration("5m")).isEqualTo(Duration.ofMinutes(5));
        assertThat(ManifestHttpConnector.parseDuration("1h")).isEqualTo(Duration.ofHours(1));
    }

    @Test
    void readsNestedJsonPath() {
        ObjectNode root = mapper.createObjectNode();
        ObjectNode main = root.putObject("main");
        main.put("temp", 15.2);
        ArrayNode weather = root.putArray("weather");
        weather.addObject().put("main", "Clear");

        assertThat(ManifestHttpConnector.readJsonPath(root, "$.main.temp").asDouble()).isEqualTo(15.2);
        assertThat(ManifestHttpConnector.readJsonPath(root, "$.weather[0].main").asText()).isEqualTo("Clear");
    }

    @Test
    void appliesApiKeyQueryAuthWhenMissingFromSourceQuery() throws Exception {
        AtomicReference<String> query = new AtomicReference<>();
        HttpServer server = startServer(exchange -> {
            query.set(exchange.getRequestURI().getRawQuery());
            respond(exchange, 200, "{\"ok\":true}");
        });
        try {
            ObjectNode spec = baseSpec("http://127.0.0.1:" + server.getAddress().getPort() + "/weather");
            ObjectNode auth = spec.putObject("auth");
            auth.put("type", "apiKey");
            auth.put("in", "query");
            auth.put("name", "appid");
            auth.put("secretRef", "OPENWEATHER_API_KEY");

            ManifestHttpConnector connector = new ManifestHttpConnector();
            connector.start(context(spec, Map.of("OPENWEATHER_API_KEY", "secret-key")));
            connector.pollOnce(spec, Duration.ofSeconds(2));
            connector.stop();

            assertThat(query.get()).contains("appid=secret-key");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void appliesBearerHeaderAuth() throws Exception {
        AtomicReference<String> authorization = new AtomicReference<>();
        HttpServer server = startServer(exchange -> {
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            respond(exchange, 200, "{\"ok\":true}");
        });
        try {
            ObjectNode spec = baseSpec("http://127.0.0.1:" + server.getAddress().getPort() + "/secure");
            ObjectNode auth = spec.putObject("auth");
            auth.put("type", "bearer");
            auth.put("secretRef", "API_TOKEN");

            ManifestHttpConnector connector = new ManifestHttpConnector();
            connector.start(context(spec, Map.of("API_TOKEN", "tok-1")));
            connector.pollOnce(spec, Duration.ofSeconds(2));
            connector.stop();

            assertThat(authorization.get()).isEqualTo("Bearer tok-1");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void stopWaitsForInFlightPollInsteadOfCountingItAsFailure() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        HttpServer server = startServer(exchange -> {
            entered.countDown();
            try {
                Thread.sleep(400);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
            respond(exchange, 200, "{\"ok\":true}");
        });
        ManifestHttpConnector connector = new ManifestHttpConnector();
        try {
            ObjectNode spec = baseSpec("http://127.0.0.1:" + server.getAddress().getPort() + "/slow");
            connector.start(context(spec, Map.of()));
            assertThat(entered.await(3, TimeUnit.SECONDS)).isTrue();
            connector.stop();

            PollMetricsSnapshot metrics = connector.pollMetrics();
            assertThat(metrics.requests()).isEqualTo(1);
            assertThat(metrics.successes()).isEqualTo(1);
            assertThat(metrics.errors()).isZero();
            assertThat(connector.status()).isEqualTo(ConnectorStatus.STOPPED);
        } finally {
            connector.stop();
            server.stop(0);
        }
    }

    @Test
    void successfulPollRecordsAttemptAndSuccess() throws Exception {
        HttpServer server = startServer(exchange -> respond(exchange, 200, "{\"ok\":true}"));
        ManifestHttpConnector connector = new ManifestHttpConnector();
        try {
            ObjectNode spec = baseSpec("http://127.0.0.1:" + server.getAddress().getPort() + "/ok");
            connector.start(context(spec, Map.of()));
            await(() -> connector.pollMetrics().successes() >= 1);
            connector.stop();

            PollMetricsSnapshot metrics = connector.pollMetrics();
            assertThat(metrics.requests()).isGreaterThanOrEqualTo(1);
            assertThat(metrics.successes()).isEqualTo(metrics.requests());
            assertThat(metrics.errors()).isZero();
            assertThat(metrics.successRatio()).isEqualTo(1.0);
            assertThat(metrics.errorRate()).isEqualTo(0.0);
        } finally {
            connector.stop();
            server.stop(0);
        }
    }

    @Test
    void upstream5xxCountsAsPollFailureWithoutFailingFast() throws Exception {
        HttpServer server = startServer(exchange -> respond(exchange, 503, "{\"error\":true}"));
        ManifestHttpConnector connector = new ManifestHttpConnector();
        try {
            ObjectNode spec = baseSpec("http://127.0.0.1:" + server.getAddress().getPort() + "/fail");
            connector.start(context(spec, Map.of()));
            await(() -> connector.pollMetrics().errors() >= 1);
            assertThat(connector.status()).isEqualTo(ConnectorStatus.RUNNING);
            connector.stop();

            PollMetricsSnapshot metrics = connector.pollMetrics();
            assertThat(metrics.requests()).isGreaterThanOrEqualTo(1);
            assertThat(metrics.successes()).isZero();
            assertThat(metrics.errors()).isEqualTo(metrics.requests());
            assertThat(metrics.successRatio()).isEqualTo(0.0);
            assertThat(metrics.errorRate()).isEqualTo(1.0);
        } finally {
            connector.stop();
            server.stop(0);
        }
    }

    @Test
    void rateLimitAndClientErrorsCountAsPollFailures() throws Exception {
        AtomicInteger status = new AtomicInteger(429);
        HttpServer server = startServer(exchange -> respond(exchange, status.get(), "{\"error\":true}"));
        ManifestHttpConnector connector = new ManifestHttpConnector();
        try {
            ObjectNode spec = baseSpec("http://127.0.0.1:" + server.getAddress().getPort() + "/limited");
            connector.start(context(spec, Map.of()));
            await(() -> connector.pollMetrics().errors() >= 1);
            assertThat(connector.status()).isEqualTo(ConnectorStatus.RUNNING);

            status.set(404);
            try {
                connector.pollOnce(spec, Duration.ofSeconds(2));
            } catch (Exception ignored) {
                // pollOnce surfaces 4xx; metrics still record the failure
            }
            connector.stop();

            PollMetricsSnapshot metrics = connector.pollMetrics();
            assertThat(metrics.requests()).isGreaterThanOrEqualTo(2);
            assertThat(metrics.successes()).isZero();
            assertThat(metrics.errors()).isEqualTo(metrics.requests());
        } finally {
            connector.stop();
            server.stop(0);
        }
    }

    @Test
    void parseErrorsCountAsPollFailures() throws Exception {
        HttpServer server = startServer(exchange -> respond(exchange, 200, "not-json"));
        ManifestHttpConnector connector = new ManifestHttpConnector();
        try {
            ObjectNode spec = baseSpec("http://127.0.0.1:" + server.getAddress().getPort() + "/bad-json");
            connector.start(context(spec, Map.of()));
            await(() -> connector.pollMetrics().errors() >= 1);
            assertThat(connector.status()).isEqualTo(ConnectorStatus.RUNNING);
            connector.stop();

            PollMetricsSnapshot metrics = connector.pollMetrics();
            assertThat(metrics.successes()).isZero();
            assertThat(metrics.errors()).isGreaterThanOrEqualTo(1);
        } finally {
            connector.stop();
            server.stop(0);
        }
    }

    @Test
    void networkErrorsCountAsPollFailures() throws Exception {
        ManifestHttpConnector connector = new ManifestHttpConnector();
        try {
            ObjectNode spec = baseSpec("http://127.0.0.1:1/unreachable");
            connector.start(context(spec, Map.of()));
            await(() -> connector.pollMetrics().errors() >= 1);
            assertThat(connector.status()).isEqualTo(ConnectorStatus.RUNNING);
            connector.stop();

            PollMetricsSnapshot metrics = connector.pollMetrics();
            assertThat(metrics.requests()).isGreaterThanOrEqualTo(1);
            assertThat(metrics.successes()).isZero();
            assertThat(metrics.errors()).isEqualTo(metrics.requests());
        } finally {
            connector.stop();
        }
    }

    @Test
    void authFailuresStillFailFastAndCountAsPollErrors() throws Exception {
        HttpServer server = startServer(exchange -> respond(exchange, 401, "{\"error\":true}"));
        ManifestHttpConnector connector = new ManifestHttpConnector();
        try {
            ObjectNode spec = baseSpec("http://127.0.0.1:" + server.getAddress().getPort() + "/auth");
            connector.start(context(spec, Map.of()));
            await(() -> connector.status() == ConnectorStatus.FAILED);
            connector.stop();

            PollMetricsSnapshot metrics = connector.pollMetrics();
            assertThat(metrics.requests()).isGreaterThanOrEqualTo(1);
            assertThat(metrics.successes()).isZero();
            assertThat(metrics.errors()).isGreaterThanOrEqualTo(1);
        } finally {
            connector.stop();
            server.stop(0);
        }
    }

    @Test
    void collectionResponseEmitsOneRecordPerItem() throws Exception {
        HttpServer server = startServer(exchange -> respond(
                exchange,
                200,
                """
                        {"metadata":{"count":2,"title":"Past Hour"},"features":[
                          {"id":"a","properties":{"mag":1.2,"place":"A"}},
                          {"id":"b","properties":{"mag":2.4,"place":"B"}}
                        ]}
                        """));
        List<ConnectorEvent> events = new ArrayList<>();
        ManifestHttpConnector connector = new ManifestHttpConnector();
        try {
            ObjectNode spec = baseSpec("http://127.0.0.1:" + server.getAddress().getPort() + "/quakes");
            ObjectNode fields = ((ObjectNode) spec.path("map")).putObject("fields");
            fields.put("count", "$.metadata.count");
            fields.put("id", "$.features[*].id");
            fields.put("mag", "$.features[*].properties.mag");
            fields.put("place", "$.features[*].properties.place");
            connector.start(capturingContext(spec, events));
            await(() -> connector.pollMetrics().successes() >= 1);
            connector.stop();

            assertThat(events).hasSize(2);
            assertThat(events.get(0).payload()).containsEntry("id", "a").containsEntry("mag", 1.2).containsEntry("place", "A");
            assertThat(events.get(1).payload()).containsEntry("id", "b").containsEntry("mag", 2.4).containsEntry("place", "B");
            assertThat(events.get(0).payload()).containsEntry("count", 2);
            assertThat(events.get(1).payload()).containsEntry("count", 2);
        } finally {
            connector.stop();
            server.stop(0);
        }
    }

    @Test
    void savedFirstItemPathsStillEmitOneRecordPerItem() throws Exception {
        HttpServer server = startServer(exchange -> respond(
                exchange,
                200,
                """
                        {"metadata":{"count":2},"features":[
                          {"id":"a","properties":{"mag":1.2}},
                          {"id":"b","properties":{"mag":2.4}}
                        ]}
                        """));
        List<ConnectorEvent> events = new ArrayList<>();
        ManifestHttpConnector connector = new ManifestHttpConnector();
        try {
            ObjectNode spec = baseSpec("http://127.0.0.1:" + server.getAddress().getPort() + "/quakes");
            ObjectNode fields = ((ObjectNode) spec.path("map")).putObject("fields");
            fields.put("id", "$.features[0].id");
            fields.put("mag", "$.features[0].properties.mag");
            connector.start(capturingContext(spec, events));
            await(() -> connector.pollMetrics().successes() >= 1);
            connector.stop();

            assertThat(events).hasSize(2);
            assertThat(events.get(0).payload()).containsEntry("id", "a").containsEntry("mag", 1.2);
            assertThat(events.get(1).payload()).containsEntry("id", "b").containsEntry("mag", 2.4);
        } finally {
            connector.stop();
            server.stop(0);
        }
    }

    @Test
    void missingMappedFieldsAreOmittedAndDoNotFailThePoll() throws Exception {
        HttpServer server = startServer(exchange -> respond(
                exchange,
                200,
                "{\"latitude\":55.75,\"current\":{\"temperature_2m\":1.2}}"));
        List<ConnectorEvent> events = new ArrayList<>();
        ManifestHttpConnector connector = new ManifestHttpConnector();
        try {
            ObjectNode spec = baseSpec("http://127.0.0.1:" + server.getAddress().getPort() + "/forecast");
            ObjectNode fields = ((ObjectNode) spec.path("map")).putObject("fields");
            fields.put("temperature_2m", "$.current.temperature_2m");
            fields.put("rain", "$.hourly.rain");
            connector.start(capturingContext(spec, events));
            await(() -> connector.pollMetrics().successes() >= 1);
            connector.stop();

            assertThat(connector.pollMetrics().successes()).isGreaterThanOrEqualTo(1);
            assertThat(connector.pollMetrics().errors()).isZero();
            assertThat(events).isNotEmpty();
            assertThat(events.getFirst().payload()).containsEntry("temperature_2m", 1.2);
            assertThat(events.getFirst().payload()).doesNotContainKey("rain");
        } finally {
            connector.stop();
            server.stop(0);
        }
    }

    @Test
    void emptyMetricsUseZeroSuccessRatioAndFullErrorRate() {
        PollMetricsSnapshot empty = PollMetricsSnapshot.empty();
        assertThat(empty.requests()).isZero();
        assertThat(empty.successRatio()).isEqualTo(0.0);
        assertThat(empty.errorRate()).isEqualTo(1.0);
    }

    private ObjectNode baseSpec(String url) {
        ObjectNode spec = mapper.createObjectNode();
        spec.put("transport", "http");
        ObjectNode source = spec.putObject("source");
        source.put("method", "GET");
        source.put("url", url);
        spec.putObject("polling").put("interval", "60s").put("timeout", "2s");
        spec.putObject("output").put("topic", "connectors.test");
        spec.putObject("map").put("eventType", "TEST");
        return spec;
    }

    private ConnectorContext capturingContext(ObjectNode spec, List<ConnectorEvent> events) {
        ObjectNode manifest = mapper.createObjectNode();
        manifest.set("spec", spec);
        return new ConnectorContext() {
            @Override
            public String connectorId() {
                return "c1";
            }

            @Override
            public String executionId() {
                return "e1";
            }

            @Override
            public String versionId() {
                return "v1";
            }

            @Override
            public ConnectorMode mode() {
                return ConnectorMode.SANDBOX;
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
                return ref -> Optional.empty();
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

    private ConnectorContext context(ObjectNode spec, Map<String, String> secrets) {
        ObjectNode manifest = mapper.createObjectNode();
        manifest.set("spec", spec);
        List<ConnectorEvent> events = new ArrayList<>();
        return new ConnectorContext() {
            @Override
            public String connectorId() {
                return "c1";
            }

            @Override
            public String executionId() {
                return "e1";
            }

            @Override
            public String versionId() {
                return "v1";
            }

            @Override
            public ConnectorMode mode() {
                return ConnectorMode.SANDBOX;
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
                return ref -> Optional.ofNullable(secrets.get(ref));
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

    private static HttpServer startServer(com.sun.net.httpserver.HttpHandler handler) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", handler);
        server.start();
        return server;
    }

    private static void await(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (System.nanoTime() < deadline) {
            if (condition.getAsBoolean()) {
                return;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("condition not met within timeout");
    }

    private static void respond(com.sun.net.httpserver.HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
