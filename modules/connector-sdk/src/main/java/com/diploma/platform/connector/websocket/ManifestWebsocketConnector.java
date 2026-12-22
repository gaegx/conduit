package com.diploma.platform.connector.websocket;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import com.diploma.platform.connector.ConnectorContext;
import com.diploma.platform.connector.ConnectorErrorClass;
import com.diploma.platform.connector.ConnectorEvent;
import com.diploma.platform.connector.ConnectorException;
import com.diploma.platform.connector.ConnectorStatus;
import com.diploma.platform.connector.DataConnector;
import com.diploma.platform.connector.RunMetrics;
import com.diploma.platform.connector.http.PollMetricsSnapshot;
import com.diploma.platform.connector.support.ManifestSupport;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Declarative WebSocket connector driven by Manifest v1 {@code spec}.
 */
public final class ManifestWebsocketConnector implements DataConnector, RunMetrics {

    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final AtomicReference<ConnectorStatus> status = new AtomicReference<>(ConnectorStatus.NEW);
    private final AtomicLong requests = new AtomicLong();
    private final AtomicLong successes = new AtomicLong();
    private final AtomicLong errors = new AtomicLong();

    private ConnectorContext context;
    private WebSocket socket;
    private ScheduledExecutorService scheduler;
    private ScheduledFuture<?> heartbeatTask;

    public ManifestWebsocketConnector() {
        this(new ObjectMapper().findAndRegisterModules(), HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build());
    }

    ManifestWebsocketConnector(ObjectMapper objectMapper, HttpClient httpClient) {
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
        if (!"websocket".equalsIgnoreCase(spec.path("transport").asText())) {
            fail(new ConnectorException(ConnectorErrorClass.CONFIG, "ManifestWebsocketConnector supports transport=websocket only"));
        }
        JsonNode source = spec.path("source");
        String url = ManifestSupport.resolvePlaceholders(context, source.path("url").asText());
        if (!(url.startsWith("wss://") || url.startsWith("ws://"))) {
            fail(new ConnectorException(ConnectorErrorClass.CONFIG, "spec.source.url must be ws:// or wss://"));
        }

        WebSocket.Builder builder = httpClient.newWebSocketBuilder();
        String protocol = source.path("protocol").asText("");
        if (!protocol.isBlank()) {
            builder.subprotocols(protocol);
        }
        applyHeaders(builder, spec, source);

        requests.incrementAndGet();
        try {
            socket = builder.buildAsync(URI.create(url), new FrameListener()).join();
        } catch (RuntimeException ex) {
            errors.incrementAndGet();
            fail(new ConnectorException(ConnectorErrorClass.NETWORK, "WebSocket connect failed: " + ex.getMessage(), ex));
        }

        String subscribe = ManifestSupport.resolveJsonTemplate(context, objectMapper, source.path("subscribe").path("payload"));
        if (subscribe.isBlank() && source.path("subscribe").isObject()) {
            subscribe = ManifestSupport.resolveJsonTemplate(context, objectMapper, source.path("subscribe"));
        }
        if (!subscribe.isBlank()) {
            socket.sendText(subscribe, true).join();
        }

        JsonNode heartbeat = source.path("heartbeat");
        if (heartbeat.isObject() && heartbeat.hasNonNull("interval")) {
            Duration interval = ManifestSupport.parseDuration(heartbeat.path("interval").asText());
            String message = heartbeat.path("message").asText("ping");
            scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread thread = new Thread(r, "manifest-ws-" + context.connectorId());
                thread.setDaemon(true);
                return thread;
            });
            heartbeatTask = scheduler.scheduleAtFixedRate(() -> sendHeartbeat(message),
                    interval.toMillis(), interval.toMillis(), TimeUnit.MILLISECONDS);
        }

        status.set(ConnectorStatus.RUNNING);
    }

    @Override
    public synchronized void stop() {
        boolean failed = status.get() == ConnectorStatus.FAILED;
        if (!failed) {
            status.set(ConnectorStatus.STOPPING);
        }
        if (heartbeatTask != null) {
            heartbeatTask.cancel(true);
            heartbeatTask = null;
        }
        if (scheduler != null) {
            scheduler.shutdownNow();
            scheduler = null;
        }
        if (socket != null) {
            try {
                socket.sendClose(WebSocket.NORMAL_CLOSURE, "stop").join();
            } catch (RuntimeException ignored) {
                // already closed
            }
            socket = null;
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

    void onText(String message) {
        requests.incrementAndGet();
        try {
            JsonNode raw = parseMessage(message);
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
            context.metrics().count("connector.requests", 1, Map.of("transport", "websocket"));
        } catch (Exception ex) {
            errors.incrementAndGet();
            context.metrics().count("connector.errors", 1, Map.of("class", ConnectorErrorClass.UNKNOWN.name()));
        }
    }

    private JsonNode parseMessage(String message) throws Exception {
        String trimmed = message == null ? "" : message.trim();
        if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            return objectMapper.readTree(trimmed);
        }
        return objectMapper.getNodeFactory().textNode(message == null ? "" : message);
    }

    private void applyHeaders(WebSocket.Builder builder, JsonNode spec, JsonNode source) throws ConnectorException {
        JsonNode headers = source.path("headers");
        if (headers.isObject()) {
            headers.fields().forEachRemaining(entry -> {
                try {
                    builder.header(entry.getKey(), ManifestSupport.resolvePlaceholders(context, entry.getValue().asText()));
                } catch (ConnectorException e) {
                    throw new IllegalStateException(e);
                }
            });
        }
        JsonNode auth = spec.path("auth");
        String type = auth.path("type").asText("none");
        if (type.isBlank() || "none".equalsIgnoreCase(type)) {
            return;
        }
        String secretRef = auth.path("secretRef").asText("");
        String secret = context.secrets().get(secretRef).orElseThrow(() ->
                new ConnectorException(ConnectorErrorClass.CONFIG, "Missing secret: " + secretRef));
        if ("bearer".equalsIgnoreCase(type)) {
            builder.header("Authorization", "Bearer " + secret);
            return;
        }
        if ("apiKey".equalsIgnoreCase(type) && "header".equalsIgnoreCase(auth.path("in").asText("header"))) {
            builder.header(auth.path("name").asText(), secret);
            return;
        }
        throw new ConnectorException(ConnectorErrorClass.CONFIG, "Unsupported websocket auth type: " + type);
    }

    private void sendHeartbeat(String message) {
        WebSocket current = socket;
        if (current == null || status.get() != ConnectorStatus.RUNNING) {
            return;
        }
        try {
            current.sendText(message, true);
        } catch (RuntimeException ex) {
            errors.incrementAndGet();
        }
    }

    private void fail(ConnectorException error) throws ConnectorException {
        status.set(ConnectorStatus.FAILED);
        throw error;
    }

    private final class FrameListener implements WebSocket.Listener {
        private final StringBuilder text = new StringBuilder();

        @Override
        public void onOpen(WebSocket webSocket) {
            webSocket.request(1);
        }

        @Override
        public CompletionStage<?> onPing(WebSocket webSocket, ByteBuffer message) {
            ByteBuffer copy = ByteBuffer.allocate(message.remaining());
            copy.put(message);
            copy.flip();
            webSocket.sendPong(copy);
            webSocket.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            text.append(data);
            if (last) {
                String message = text.toString();
                text.setLength(0);
                ManifestWebsocketConnector.this.onText(message);
            }
            webSocket.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onBinary(WebSocket webSocket, ByteBuffer data, boolean last) {
            webSocket.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
            if (status.get() == ConnectorStatus.RUNNING) {
                status.set(ConnectorStatus.STOPPED);
            }
            return null;
        }

        @Override
        public void onError(WebSocket webSocket, Throwable error) {
            errors.incrementAndGet();
            status.set(ConnectorStatus.FAILED);
        }
    }
}
