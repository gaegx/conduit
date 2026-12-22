package com.diploma.platform.connector.http;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.diploma.platform.connector.ConnectorContext;
import com.diploma.platform.connector.ConnectorErrorClass;
import com.diploma.platform.connector.ConnectorEvent;
import com.diploma.platform.connector.ConnectorException;
import com.diploma.platform.connector.ConnectorStatus;
import com.diploma.platform.connector.DataConnector;
import com.diploma.platform.connector.RunMetrics;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Declarative HTTP polling connector driven by Manifest v1 {@code spec}.
 */
public final class ManifestHttpConnector implements DataConnector, RunMetrics {

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{(params|secrets)\\.([A-Za-z0-9_.-]+)}}");

    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final AtomicReference<ConnectorStatus> status = new AtomicReference<>(ConnectorStatus.NEW);
    private final AtomicLong pollRequests = new AtomicLong();
    private final AtomicLong pollSuccesses = new AtomicLong();
    private final AtomicLong pollErrors = new AtomicLong();

    private ScheduledExecutorService scheduler;
    private ScheduledFuture<?> pollTask;
    private ConnectorContext context;
    private volatile Duration pollTimeout = Duration.ofSeconds(10);

    public ManifestHttpConnector() {
        this(new ObjectMapper().findAndRegisterModules(), HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build());
    }

    ManifestHttpConnector(ObjectMapper objectMapper, HttpClient httpClient) {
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
        if (!spec.isObject()) {
            status.set(ConnectorStatus.FAILED);
            throw new ConnectorException(ConnectorErrorClass.CONFIG, "Manifest v1 spec object is required");
        }
        if (!"http".equalsIgnoreCase(spec.path("transport").asText())) {
            status.set(ConnectorStatus.FAILED);
            throw new ConnectorException(ConnectorErrorClass.CONFIG, "ManifestHttpConnector supports transport=http only");
        }

        Duration interval = parseDuration(spec.path("polling").path("interval").asText("60s"));
        Duration timeout = parseDuration(spec.path("polling").path("timeout").asText("10s"));
        this.pollTimeout = timeout;

        scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "manifest-http-" + context.connectorId());
            t.setDaemon(true);
            return t;
        });

        status.set(ConnectorStatus.RUNNING);
        pollTask = scheduler.scheduleAtFixedRate(() -> safePoll(spec, timeout), 0, interval.toMillis(), TimeUnit.MILLISECONDS);
    }

    @Override
    public synchronized void stop() {
        boolean failed = status.get() == ConnectorStatus.FAILED;
        if (!failed) {
            status.set(ConnectorStatus.STOPPING);
        }
        if (pollTask != null) {
            // Let an in-flight poll finish. Interrupting it counts a shutdown as a failed request.
            pollTask.cancel(false);
            pollTask = null;
        }
        if (scheduler != null) {
            ScheduledExecutorService stopping = scheduler;
            scheduler = null;
            stopping.shutdown();
            long waitMs = pollTimeout.toMillis() + 2_000L;
            try {
                if (!stopping.awaitTermination(waitMs, TimeUnit.MILLISECONDS)) {
                    stopping.shutdownNow();
                    stopping.awaitTermination(2, TimeUnit.SECONDS);
                }
            } catch (InterruptedException ex) {
                stopping.shutdownNow();
                Thread.currentThread().interrupt();
            }
        }
        if (!failed) {
            status.set(ConnectorStatus.STOPPED);
        }
    }

    @Override
    public ConnectorStatus status() {
        return status.get();
    }

    public PollMetricsSnapshot pollMetrics() {
        return new PollMetricsSnapshot(pollRequests.get(), pollSuccesses.get(), pollErrors.get());
    }

    private void safePoll(JsonNode spec, Duration timeout) {
        try {
            pollOnce(spec, timeout);
        } catch (ConnectorException ex) {
            System.err.println(ex.getMessage());
            context.metrics().count("connector.errors", 1, Map.of("class", ex.errorClass().name()));
            if (ex.errorClass() == ConnectorErrorClass.AUTH || ex.errorClass() == ConnectorErrorClass.CONFIG) {
                failAndCancel();
            }
        } catch (Exception ex) {
            String message = ex.getMessage();
            System.err.println("Poll failed: " + (message == null || message.isBlank()
                    ? ex.getClass().getSimpleName()
                    : message));
            context.metrics().count("connector.errors", 1, Map.of("class", ConnectorErrorClass.UNKNOWN.name()));
        }
    }

    private void failAndCancel() {
        status.set(ConnectorStatus.FAILED);
        if (pollTask != null) {
            pollTask.cancel(false);
        }
    }

    void pollOnce(JsonNode spec, Duration timeout) throws Exception {
        pollRequests.incrementAndGet();
        try {
            pollOnceInternal(spec, timeout);
            pollSuccesses.incrementAndGet();
        } catch (Exception ex) {
            pollErrors.incrementAndGet();
            throw ex;
        }
    }

    private void pollOnceInternal(JsonNode spec, Duration timeout) throws Exception {
        long started = System.currentTimeMillis();
        JsonNode source = spec.path("source");
        String method = source.path("method").asText("GET").toUpperCase();
        String url = resolvePlaceholders(source.path("url").asText());
        url = appendQuery(url, source.path("query"));

        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url)).timeout(timeout);
        JsonNode headers = source.path("headers");
        if (headers.isObject()) {
            Iterator<Map.Entry<String, JsonNode>> fields = headers.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> header = fields.next();
                builder.header(header.getKey(), resolvePlaceholders(header.getValue().asText()));
            }
        }
        url = applyAuth(spec.path("auth"), url, builder);
        builder.uri(URI.create(url));

        HttpRequest request;
        if ("GET".equals(method) || "DELETE".equals(method) || "HEAD".equals(method)) {
            request = builder.method(method, HttpRequest.BodyPublishers.noBody()).build();
        } else {
            String body = source.has("body") ? resolvePlaceholders(objectMapper.writeValueAsString(source.get("body"))) : "";
            request = builder.method(method, HttpRequest.BodyPublishers.ofString(body)).build();
        }

        HttpResponse<String> response;
        try {
            response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (IOException | InterruptedException ex) {
            if (ex instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            throw new ConnectorException(ConnectorErrorClass.NETWORK, "HTTP call failed: " + ex.getMessage(), ex);
        }

        context.metrics().timing("connector.latency_ms", System.currentTimeMillis() - started);
        context.metrics().count("connector.requests", 1, Map.of("status", String.valueOf(response.statusCode())));

        int code = response.statusCode();
        if (code == 401 || code == 403) {
            throw new ConnectorException(ConnectorErrorClass.AUTH, "Upstream returned " + code);
        }
        if (code == 429) {
            throw new ConnectorException(ConnectorErrorClass.RATE_LIMIT, "Upstream rate limited");
        }
        if (code >= 400 && code < 500) {
            throw new ConnectorException(ConnectorErrorClass.UPSTREAM_4XX, "Upstream returned " + code);
        }
        if (code >= 500) {
            throw new ConnectorException(ConnectorErrorClass.UPSTREAM_5XX, "Upstream returned " + code);
        }

        JsonNode raw = objectMapper.readTree(response.body());
        String eventType = spec.path("map").path("eventType").asText("RAW");
        String topic = spec.path("output").path("topic").asText("connectors.raw");
        for (CollectedRecord record : collect(spec.path("map"), raw)) {
            context.events().emit(new ConnectorEvent(
                    eventType,
                    Instant.now(),
                    topic,
                    record.payload(),
                    record.raw(),
                    Map.of(
                            "connectorId", context.connectorId(),
                            "executionId", context.executionId(),
                            "httpStatus", String.valueOf(code))));
        }
    }

    private List<CollectedRecord> collect(JsonNode mapNode, JsonNode raw) {
        String collection = collectionPath(mapNode.path("fields"));
        if (collection == null) {
            return List.of(new CollectedRecord(project(mapNode, raw, null, -1), raw));
        }
        JsonNode array = readJsonPath(raw, collection);
        if (array == null || !array.isArray()) {
            return List.of(new CollectedRecord(project(mapNode, raw, null, -1), raw));
        }
        List<CollectedRecord> records = new ArrayList<>();
        for (int index = 0; index < array.size(); index++) {
            records.add(new CollectedRecord(project(mapNode, raw, collection, index), array.get(index)));
        }
        return records;
    }

    private static String collectionPath(JsonNode fields) {
        if (fields == null || !fields.isObject()) {
            return null;
        }
        String found = null;
        Iterator<Map.Entry<String, JsonNode>> it = fields.fields();
        while (it.hasNext()) {
            String path = it.next().getValue().asText("");
            int marker = collectionMarker(path);
            if (marker < 0) {
                continue;
            }
            String prefix = path.substring(0, marker);
            if (found == null) {
                found = prefix;
            } else if (!found.equals(prefix)) {
                return null;
            }
        }
        return found;
    }

    private static int collectionMarker(String path) {
        int star = path.indexOf("[*]");
        int zero = path.indexOf("[0]");
        if (star < 0) {
            return zero;
        }
        if (zero < 0) {
            return star;
        }
        return Math.min(star, zero);
    }

    private Map<String, Object> project(JsonNode mapNode, JsonNode raw) {
        return project(mapNode, raw, null, -1);
    }

    private record CollectedRecord(Map<String, Object> payload, JsonNode raw) {
    }

    private Map<String, Object> project(JsonNode mapNode, JsonNode raw, String collection, int index) {
        Map<String, Object> projected = new HashMap<>();
        JsonNode fields = mapNode.path("fields");
        if (!fields.isObject()) {
            projected.put("raw", raw);
            return projected;
        }
        Iterator<Map.Entry<String, JsonNode>> it = fields.fields();
        while (it.hasNext()) {
            Map.Entry<String, JsonNode> field = it.next();
            String path = field.getValue().asText();
            if (collection != null && index >= 0 && path.startsWith(collection)) {
                path = collection + "[" + index + "]" + path.substring(collection.length() + 3);
            }
            path = path.replace("[*]", "[0]");
            JsonNode value = readJsonPath(raw, path);
            if (value == null || value.isMissingNode() || value.isNull()) {
                continue;
            }
            projected.put(field.getKey(), objectMapper.convertValue(value, Object.class));
        }
        return projected;
    }

    /**
     * Minimal JSONPath subset: {@code $.a.b[0].c}. Collection maps use {@code [*]} or {@code [0]}.
     */
    static JsonNode readJsonPath(JsonNode root, String path) {
        if (path == null || path.isBlank()) {
            return root;
        }
        String normalized = path.startsWith("$.") ? path.substring(2) : path.startsWith("$") ? path.substring(1) : path;
        if (normalized.startsWith(".")) {
            normalized = normalized.substring(1);
        }
        JsonNode current = root;
        if (normalized.isBlank()) {
            return current;
        }
        String[] parts = normalized.split("\\.");
        for (String part : parts) {
            if (current == null || current.isMissingNode()) {
                return current;
            }
            int bracket = part.indexOf('[');
            if (bracket < 0) {
                current = current.path(part);
                continue;
            }
            String name = part.substring(0, bracket);
            if (!name.isBlank()) {
                current = current.path(name);
            }
            while (bracket >= 0) {
                int end = part.indexOf(']', bracket);
                int index = Integer.parseInt(part.substring(bracket + 1, end));
                current = current.path(index);
                bracket = part.indexOf('[', end);
            }
        }
        return current;
    }

    private String applyAuth(JsonNode auth, String url, HttpRequest.Builder builder) throws ConnectorException {
        if (auth == null || !auth.isObject()) {
            return url;
        }
        String type = auth.path("type").asText("none");
        if (type.isBlank() || "none".equalsIgnoreCase(type)) {
            return url;
        }
        String secretRef = auth.path("secretRef").asText("");
        if (secretRef.isBlank()) {
            throw new ConnectorException(ConnectorErrorClass.CONFIG, "auth.secretRef is required for type " + type);
        }
        String secret = context.secrets().get(secretRef).orElseThrow(() ->
                new ConnectorException(ConnectorErrorClass.CONFIG, "Missing secret: " + secretRef));

        return switch (type.toLowerCase()) {
            case "apikey" -> applyApiKey(auth, url, builder, secret);
            case "bearer" -> {
                builder.setHeader("Authorization", "Bearer " + secret);
                yield url;
            }
            case "basic" -> {
                String encoded = Base64.getEncoder().encodeToString(secret.getBytes(StandardCharsets.UTF_8));
                builder.setHeader("Authorization", "Basic " + encoded);
                yield url;
            }
            default -> throw new ConnectorException(ConnectorErrorClass.CONFIG, "Unsupported auth type: " + type);
        };
    }

    private String applyApiKey(JsonNode auth, String url, HttpRequest.Builder builder, String secret)
            throws ConnectorException {
        String location = auth.path("in").asText("header");
        String name = auth.path("name").asText("");
        if (name.isBlank()) {
            throw new ConnectorException(ConnectorErrorClass.CONFIG, "auth.name is required for apiKey");
        }
        if ("query".equalsIgnoreCase(location)) {
            if (urlContainsQueryParam(url, name)) {
                return url;
            }
            String separator = url.contains("?") ? "&" : "?";
            return url + separator
                    + URLEncoder.encode(name, StandardCharsets.UTF_8)
                    + "="
                    + URLEncoder.encode(secret, StandardCharsets.UTF_8);
        }
        if ("header".equalsIgnoreCase(location) || "cookie".equalsIgnoreCase(location)) {
            if ("cookie".equalsIgnoreCase(location)) {
                builder.setHeader("Cookie", name + "=" + secret);
            } else {
                builder.setHeader(name, secret);
            }
            return url;
        }
        throw new ConnectorException(ConnectorErrorClass.CONFIG, "Unsupported auth.in: " + location);
    }

    private static boolean urlContainsQueryParam(String url, String name) {
        int queryStart = url.indexOf('?');
        if (queryStart < 0 || queryStart == url.length() - 1) {
            return false;
        }
        String[] pairs = url.substring(queryStart + 1).split("&");
        for (String pair : pairs) {
            int eq = pair.indexOf('=');
            String key = eq < 0 ? pair : pair.substring(0, eq);
            if (name.equals(key) || name.equals(java.net.URLDecoder.decode(key, StandardCharsets.UTF_8))) {
                return true;
            }
        }
        return false;
    }

    private String appendQuery(String url, JsonNode query) throws ConnectorException {
        if (query == null || !query.isObject() || query.isEmpty()) {
            return url;
        }
        StringBuilder sb = new StringBuilder(url);
        sb.append(url.contains("?") ? "&" : "?");
        boolean first = true;
        Iterator<Map.Entry<String, JsonNode>> fields = query.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> entry = fields.next();
            if (!first) {
                sb.append('&');
            }
            first = false;
            String value = resolvePlaceholders(entry.getValue().asText());
            sb.append(URLEncoder.encode(entry.getKey(), StandardCharsets.UTF_8))
                    .append('=')
                    .append(URLEncoder.encode(value, StandardCharsets.UTF_8));
        }
        return sb.toString();
    }

    private String resolvePlaceholders(String template) throws ConnectorException {
        if (template == null) {
            return "";
        }
        Matcher matcher = PLACEHOLDER.matcher(template);
        StringBuffer sb = new StringBuffer();
        while (matcher.find()) {
            String kind = matcher.group(1);
            String name = matcher.group(2);
            String replacement;
            if ("params".equals(kind)) {
                replacement = context.param(name).orElseThrow(() ->
                        new ConnectorException(ConnectorErrorClass.CONFIG, "Missing param: " + name));
            } else {
                replacement = context.secrets().get(name).orElseThrow(() ->
                        new ConnectorException(ConnectorErrorClass.CONFIG, "Missing secret: " + name));
            }
            matcher.appendReplacement(sb, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(sb);
        return sb.toString();
    }

    static Duration parseDuration(String raw) {
        if (raw == null || raw.isBlank()) {
            return Duration.ofSeconds(60);
        }
        char unit = raw.charAt(raw.length() - 1);
        long amount = Long.parseLong(raw.substring(0, raw.length() - 1));
        return switch (unit) {
            case 's' -> Duration.ofSeconds(amount);
            case 'm' -> Duration.ofMinutes(amount);
            case 'h' -> Duration.ofHours(amount);
            default -> throw new IllegalArgumentException("Unsupported duration: " + raw);
        };
    }
}
