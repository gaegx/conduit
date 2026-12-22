package com.diploma.platform.runner;

import java.time.Duration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;

import com.diploma.platform.connector.ConnectorContext;
import com.diploma.platform.connector.ConnectorMode;
import com.diploma.platform.connector.ConnectorStatus;
import com.diploma.platform.connector.DataConnector;
import com.diploma.platform.connector.EventEmitter;
import com.diploma.platform.connector.MetricEmitter;
import com.diploma.platform.connector.RunMetrics;
import com.diploma.platform.connector.SecretsProvider;
import com.diploma.platform.connector.http.ManifestHttpConnector;
import com.diploma.platform.connector.http.PollMetricsSnapshot;
import com.diploma.platform.connector.webhook.ManifestWebhookConnector;
import com.diploma.platform.connector.websocket.ManifestWebsocketConnector;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Container entrypoint: load Manifest v1 from env and run the transport connector.
 */
public final class ConnectorMain {

    private ConnectorMain() {
    }

    public static void main(String[] args) throws Exception {
        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        Map<String, String> env = System.getenv();

        JsonNode manifest = mapper.readTree(required(env, "MANIFEST_JSON"));
        if (!manifest.hasNonNull("apiVersion") || !manifest.path("spec").isObject()) {
            System.err.println("MANIFEST_JSON must be Connector Manifest v1 (apiVersion + spec)");
            System.exit(2);
            return;
        }

        Map<String, String> params = readParams(mapper, env.getOrDefault("PARAMS_JSON", "{}"));
        params.putIfAbsent("message", "sandbox-hello");
        params.putIfAbsent("city", "Moscow");

        ConnectorMode mode = parseMode(env.getOrDefault("MODE", "SANDBOX"));
        Duration sandboxDuration = Duration.ofSeconds(Long.parseLong(env.getOrDefault("SANDBOX_DURATION_SEC", "20")));

        EventEmitter events = event -> logJson(mapper, Map.of(
                "type", "event",
                "eventType", event.eventType(),
                "topic", event.topic(),
                "payload", event.payload(),
                "metadata", event.metadata()));

        MetricEmitter metrics = new LoggingMetricEmitter(mapper);
        SecretsProvider secrets = ref -> resolveSecret(env, ref);

        ConnectorContext context = new EnvConnectorContext(
                env.getOrDefault("CONNECTOR_ID", "unknown"),
                env.getOrDefault("EXECUTION_ID", "unknown"),
                env.getOrDefault("VERSION_ID", "unknown"),
                mode,
                manifest,
                Map.copyOf(params),
                secrets,
                events,
                metrics);

        DataConnector connector = createConnector(manifest);
        Runtime.getRuntime().addShutdownHook(new Thread(connector::stop, "connector-shutdown"));
        connector.start(context);

        if (mode == ConnectorMode.SANDBOX) {
            Thread.sleep(sandboxDuration.toMillis());
            ConnectorStatus status = connector.status();
            connector.stop();
            PollMetricsSnapshot pollMetrics = metricsOf(connector);
            logJson(mapper, Map.of("type", "status", "status", status.name()));
            System.out.println(sandboxSummaryJson(mapper, pollMetrics));
            System.exit(sandboxExitCode(status, pollMetrics));
            return;
        }

        new CountDownLatch(1).await();
    }

    static DataConnector createConnector(JsonNode manifest) {
        String transport = manifest.path("spec").path("transport").asText("http").trim().toLowerCase();
        return switch (transport) {
            case "websocket" -> new ManifestWebsocketConnector();
            case "webhook" -> new ManifestWebhookConnector();
            case "http", "" -> new ManifestHttpConnector();
            default -> throw new IllegalArgumentException("Unsupported transport: " + transport);
        };
    }

    static PollMetricsSnapshot metricsOf(DataConnector connector) {
        if (connector instanceof RunMetrics metrics) {
            return metrics.pollMetrics();
        }
        return PollMetricsSnapshot.empty();
    }

    static String sandboxSummaryJson(ObjectMapper mapper, PollMetricsSnapshot metrics) {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("type", "summary");
        summary.put("requests", metrics.requests());
        summary.put("successes", metrics.successes());
        summary.put("errors", metrics.errors());
        summary.put("successRatio", metrics.successRatio());
        summary.put("errorRate", metrics.errorRate());
        try {
            return mapper.writeValueAsString(summary);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to serialize sandbox summary", ex);
        }
    }

    static int sandboxExitCode(ConnectorStatus status, PollMetricsSnapshot metrics) {
        if (status == ConnectorStatus.FAILED || metrics.requests() == 0 || metrics.successes() == 0) {
            return 1;
        }
        return 0;
    }

    static Optional<String> resolveSecret(Map<String, String> env, String ref) {
        String exact = env.get(ref);
        if (exact != null && !exact.isBlank()) {
            return Optional.of(exact);
        }
        String prefixed = env.get("SECRET_" + ref);
        if (prefixed != null && !prefixed.isBlank()) {
            return Optional.of(prefixed);
        }
        return Optional.empty();
    }

    private static Map<String, String> readParams(ObjectMapper mapper, String raw) throws Exception {
        JsonNode paramsNode = mapper.readTree(raw);
        Map<String, String> params = new HashMap<>();
        if (paramsNode.isObject()) {
            paramsNode.fields().forEachRemaining(e -> params.put(e.getKey(), e.getValue().asText()));
        }
        return params;
    }

    private static String required(Map<String, String> env, String key) {
        String value = env.get(key);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Missing required env " + key);
        }
        return value;
    }

    private static ConnectorMode parseMode(String raw) {
        try {
            return ConnectorMode.valueOf(raw.trim().toUpperCase());
        } catch (RuntimeException ex) {
            return ConnectorMode.SANDBOX;
        }
    }

    private static void logJson(ObjectMapper mapper, Map<String, ?> payload) {
        try {
            System.out.println(mapper.writeValueAsString(payload));
        } catch (Exception ignored) {
            // best-effort
        }
    }

    private record LoggingMetricEmitter(ObjectMapper mapper) implements MetricEmitter {
        @Override
        public void count(String name, long delta, Map<String, String> tags) {
            logJson(mapper, Map.of("type", "metric", "kind", "count", "name", name, "value", delta, "tags", safe(tags)));
        }

        @Override
        public void gauge(String name, double value, Map<String, String> tags) {
            logJson(mapper, Map.of("type", "metric", "kind", "gauge", "name", name, "value", value, "tags", safe(tags)));
        }

        @Override
        public void timing(String name, long durationMs, Map<String, String> tags) {
            logJson(mapper, Map.of("type", "metric", "kind", "timing", "name", name, "value", durationMs, "tags", safe(tags)));
        }

        private static Map<String, String> safe(Map<String, String> tags) {
            return tags == null ? Map.of() : tags;
        }
    }

    record EnvConnectorContext(
            String connectorId,
            String executionId,
            String versionId,
            ConnectorMode mode,
            JsonNode config,
            Map<String, String> params,
            SecretsProvider secrets,
            EventEmitter events,
            MetricEmitter metrics
    ) implements ConnectorContext {
    }
}
