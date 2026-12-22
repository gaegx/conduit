package com.diploma.platform.connector.webhook;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import com.diploma.platform.connector.ConnectorContext;
import com.diploma.platform.connector.ConnectorErrorClass;
import com.diploma.platform.connector.ConnectorEvent;
import com.diploma.platform.connector.ConnectorException;
import com.diploma.platform.connector.ConnectorMode;
import com.diploma.platform.connector.ConnectorStatus;
import com.diploma.platform.connector.DataConnector;
import com.diploma.platform.connector.RunMetrics;
import com.diploma.platform.connector.http.PollMetricsSnapshot;
import com.diploma.platform.connector.support.ManifestSupport;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * Declarative webhook receiver driven by Manifest v1 {@code spec}.
 *
 * <p>In SANDBOX the runner posts one local probe so the pipeline can measure the handler.
 * PRODUCTION waits for inbound deliveries.
 */
public final class ManifestWebhookConnector implements DataConnector, RunMetrics {

    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final AtomicReference<ConnectorStatus> status = new AtomicReference<>(ConnectorStatus.NEW);
    private final AtomicLong requests = new AtomicLong();
    private final AtomicLong successes = new AtomicLong();
    private final AtomicLong errors = new AtomicLong();

    private ConnectorContext context;
    private HttpServer server;
    private String path = "/webhook";

    public ManifestWebhookConnector() {
        this(new ObjectMapper().findAndRegisterModules(), HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build());
    }

    ManifestWebhookConnector(ObjectMapper objectMapper, HttpClient httpClient) {
        this.objectMapper = objectMapper;
        this.httpClient = httpClient;
    }

    @Override
    public synchronized void start(ConnectorContext context) throws Exception {
        if (status.get() == ConnectorStatus.RUNNING) {
            return;
        }
        this.context = context;
        status.set(ConnectorStatus.STARTING);

        JsonNode spec = context.config().path("spec");
        if (!"webhook".equalsIgnoreCase(spec.path("transport").asText())) {
            status.set(ConnectorStatus.FAILED);
            throw new ConnectorException(ConnectorErrorClass.CONFIG, "ManifestWebhookConnector supports transport=webhook only");
        }
        String configuredPath = spec.path("source").path("path").asText("/webhook");
        path = configuredPath.startsWith("/") ? configuredPath : "/" + configuredPath;
        int port = webhookPort();

        server = HttpServer.create(new InetSocketAddress("0.0.0.0", port), 0);
        server.createContext(path, this::handle);
        server.start();
        status.set(ConnectorStatus.RUNNING);

        if (context.mode() == ConnectorMode.SANDBOX) {
            probeLocal();
        }
    }

    @Override
    public synchronized void stop() {
        boolean failed = status.get() == ConnectorStatus.FAILED;
        if (!failed) {
            status.set(ConnectorStatus.STOPPING);
        }
        if (server != null) {
            server.stop(0);
            server = null;
        }
        if (!failed) {
            status.set(ConnectorStatus.STOPPED);
        }
    }

    @Override
    public ConnectorStatus status() {
        return status.get();
    }

    @Override
    public PollMetricsSnapshot pollMetrics() {
        return new PollMetricsSnapshot(requests.get(), successes.get(), errors.get());
    }

    int boundPort() {
        return server == null ? -1 : server.getAddress().getPort();
    }

    static int webhookPort() {
        String configured = System.getProperty("webhook.port");
        if (configured == null || configured.isBlank()) {
            configured = System.getenv().getOrDefault("WEBHOOK_PORT", "8090");
        }
        return Integer.parseInt(configured);
    }

    private void handle(HttpExchange exchange) throws IOException {
        requests.incrementAndGet();
        try {
            if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
                errors.incrementAndGet();
                write(exchange, 405, "{\"error\":\"POST required\"}");
                return;
            }
            if (!authorized(exchange)) {
                errors.incrementAndGet();
                write(exchange, 401, "{\"error\":\"unauthorized\"}");
                return;
            }
            byte[] body = exchange.getRequestBody().readAllBytes();
            JsonNode raw = parseBody(body);
            JsonNode spec = context.config().path("spec");
            Map<String, Object> payload = ManifestSupport.project(objectMapper, spec.path("map"), raw);
            String eventType = spec.path("map").path("eventType").asText("RAW");
            String topic = spec.path("output").path("topic").asText("connectors.raw");
            context.events().emit(new ConnectorEvent(
                    eventType,
                    Instant.now(),
                    topic,
                    payload,
                    raw,
                    Map.of(
                            "connectorId", context.connectorId(),
                            "executionId", context.executionId())));
            successes.incrementAndGet();
            context.metrics().count("connector.requests", 1, Map.of("transport", "webhook"));
            write(exchange, 202, "{\"status\":\"accepted\"}");
        } catch (Exception ex) {
            errors.incrementAndGet();
            context.metrics().count("connector.errors", 1, Map.of("class", ConnectorErrorClass.UNKNOWN.name()));
            write(exchange, 400, "{\"error\":\"invalid payload\"}");
        }
    }

    private boolean authorized(HttpExchange exchange) {
        JsonNode auth = context.config().path("spec").path("auth");
        String type = auth.path("type").asText("none");
        if (type.isBlank() || "none".equalsIgnoreCase(type)) {
            return true;
        }
        String secretRef = auth.path("secretRef").asText("");
        String secret = context.secrets().get(secretRef).orElse("");
        if (secret.isBlank()) {
            return false;
        }
        if ("bearer".equalsIgnoreCase(type)) {
            String header = exchange.getRequestHeaders().getFirst("Authorization");
            return ("Bearer " + secret).equals(header);
        }
        if ("apiKey".equalsIgnoreCase(type)) {
            String name = auth.path("name").asText("X-Api-Key");
            String header = exchange.getRequestHeaders().getFirst(name);
            return secret.equals(header);
        }
        return false;
    }

    private JsonNode parseBody(byte[] body) throws IOException {
        if (body == null || body.length == 0) {
            return objectMapper.createObjectNode();
        }
        String text = new String(body, StandardCharsets.UTF_8).trim();
        if (text.startsWith("{") || text.startsWith("[")) {
            return objectMapper.readTree(text);
        }
        return objectMapper.getNodeFactory().textNode(text);
    }

    private void probeLocal() throws ConnectorException {
        try {
            String url = "http://127.0.0.1:" + boundPort() + path;
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(5))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(
                            "{\"sandbox\":true,\"connectorId\":\"" + context.connectorId() + "\",\"price\":1}"));
            applyProbeAuth(builder);
            HttpResponse<String> response = httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() >= 400) {
                throw new ConnectorException(ConnectorErrorClass.CONFIG, "Webhook sandbox probe returned " + response.statusCode());
            }
        } catch (ConnectorException e) {
            status.set(ConnectorStatus.FAILED);
            throw e;
        } catch (Exception e) {
            status.set(ConnectorStatus.FAILED);
            throw new ConnectorException(ConnectorErrorClass.NETWORK, "Webhook sandbox probe failed: " + e.getMessage(), e);
        }
    }

    private void applyProbeAuth(HttpRequest.Builder builder) {
        JsonNode auth = context.config().path("spec").path("auth");
        String type = auth.path("type").asText("none");
        if ("bearer".equalsIgnoreCase(type)) {
            context.secrets().get(auth.path("secretRef").asText()).ifPresent(secret ->
                    builder.header("Authorization", "Bearer " + secret));
        } else if ("apiKey".equalsIgnoreCase(type)) {
            context.secrets().get(auth.path("secretRef").asText()).ifPresent(secret ->
                    builder.header(auth.path("name").asText("X-Api-Key"), secret));
        }
    }

    private static void write(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
