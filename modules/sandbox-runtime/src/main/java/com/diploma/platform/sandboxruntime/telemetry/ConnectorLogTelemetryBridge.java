package com.diploma.platform.sandboxruntime.telemetry;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;

import com.diploma.platform.events.EventEnvelope;
import com.diploma.platform.events.EventType;
import com.diploma.platform.events.PipelineStageName;
import com.diploma.platform.sandboxruntime.docker.SandboxSpec;
import com.diploma.platform.sandboxruntime.messaging.FactPublisher;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.async.ResultCallback;
import com.github.dockerjava.api.model.Frame;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Follows connector container stdout and republishes runner JSON lines as telemetry facts.
 */
@Component
public class ConnectorLogTelemetryBridge {

    private static final Logger log = LoggerFactory.getLogger(ConnectorLogTelemetryBridge.class);

    private final DockerClient dockerClient;
    private final FactPublisher factPublisher;
    private final ConnectorLogLineParser parser;
    private final ObjectMapper objectMapper;
    private final ExecutorService executor = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "connector-log-tail");
        t.setDaemon(true);
        return t;
    });
    private final Map<String, TailSession> sessions = new ConcurrentHashMap<>();

    @Autowired
    public ConnectorLogTelemetryBridge(FactPublisher factPublisher, ObjectMapper objectMapper) {
        this(com.diploma.platform.sandboxruntime.docker.DockerSandboxExecutor.createDockerClient(),
                factPublisher,
                objectMapper);
    }

    ConnectorLogTelemetryBridge(DockerClient dockerClient, FactPublisher factPublisher, ObjectMapper objectMapper) {
        this.dockerClient = dockerClient;
        this.factPublisher = factPublisher;
        this.objectMapper = objectMapper;
        this.parser = new ConnectorLogLineParser(objectMapper);
    }

    public void start(String instanceId, SandboxSpec spec) {
        stop(instanceId);
        AtomicBoolean running = new AtomicBoolean(true);
        Future<?> future = executor.submit(() -> follow(instanceId, spec, running));
        sessions.put(instanceId, new TailSession(running, future));
    }

    public void stop(String instanceId) {
        TailSession session = sessions.remove(instanceId);
        if (session == null) {
            return;
        }
        session.running().set(false);
        session.future().cancel(true);
    }

    private void follow(String instanceId, SandboxSpec spec, AtomicBoolean running) {
        StringBuilder buffer = new StringBuilder();
        try {
            dockerClient.logContainerCmd(instanceId)
                    .withStdOut(true)
                    .withStdErr(true)
                    .withFollowStream(true)
                    .withTailAll()
                    .exec(new ResultCallback.Adapter<Frame>() {
                        @Override
                        public void onNext(Frame frame) {
                            if (!running.get() || frame.getPayload() == null) {
                                return;
                            }
                            buffer.append(new String(frame.getPayload()));
                            int newline;
                            while ((newline = indexOfNewline(buffer)) >= 0) {
                                String line = buffer.substring(0, newline);
                                buffer.delete(0, newline + 1);
                                handleLine(spec, line);
                            }
                        }

                        @Override
                        public void onComplete() {
                            flushRemainder(spec, buffer);
                            sessions.remove(instanceId);
                        }

                        @Override
                        public void onError(Throwable throwable) {
                            if (running.get()) {
                                log.debug("Log follow ended for {}: {}", instanceId, throwable.toString());
                            }
                            sessions.remove(instanceId);
                        }
                    })
                    .awaitCompletion();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            if (running.get()) {
                log.warn("Failed to follow logs for {}: {}", instanceId, e.toString());
            }
        } finally {
            sessions.remove(instanceId);
        }
    }

    private void flushRemainder(SandboxSpec spec, StringBuilder buffer) {
        if (!buffer.isEmpty()) {
            handleLine(spec, buffer.toString());
            buffer.setLength(0);
        }
    }

    void handleLine(SandboxSpec spec, String line) {
        parser.parse(line).ifPresent(parsed -> publish(spec, parsed));
    }

    private void publish(SandboxSpec spec, ConnectorLogLineParser.ParsedLine parsed) {
        PipelineStageName stage = "PRODUCTION".equalsIgnoreCase(spec.mode())
                ? PipelineStageName.RUNNING
                : PipelineStageName.SANDBOX;

        if ("status".equals(parsed.type())) {
            ObjectNode payload = objectMapper.createObjectNode();
            payload.put("status", parsed.body().path("status").asText());
            payload.put("source", "connector-runner");
            factPublisher.publish(envelope(spec, EventType.SANDBOX_PROGRESS, stage, payload));
            return;
        }

        if ("metric".equals(parsed.type())) {
            ObjectNode payload = objectMapper.createObjectNode();
            payload.put("name", parsed.body().path("name").asText());
            payload.put("kind", parsed.body().path("kind").asText());
            payload.set("value", parsed.body().get("value"));
            payload.set("tags", parsed.body().path("tags").isMissingNode()
                    ? objectMapper.createObjectNode()
                    : parsed.body().get("tags"));
            payload.put("source", "connector-runner");
            factPublisher.publish(envelope(spec, EventType.TELEMETRY_METRIC, stage, payload));
            return;
        }

        if ("event".equals(parsed.type())) {
            ObjectNode payload = objectMapper.createObjectNode();
            payload.put("eventType", parsed.body().path("eventType").asText());
            payload.put("topic", parsed.body().path("topic").asText());
            payload.set("payload", parsed.body().get("payload"));
            payload.set("metadata", parsed.body().get("metadata"));
            payload.put("source", "connector-runner");
            factPublisher.publish(envelope(spec, EventType.TELEMETRY_EVENT, stage, payload));
        }
    }

    private EventEnvelope envelope(SandboxSpec spec, EventType type, PipelineStageName stage, JsonNode payload) {
        return new EventEnvelope(
                UUID.randomUUID().toString(),
                type,
                spec.connectorId(),
                spec.executionId(),
                spec.versionId(),
                stage,
                Instant.now(),
                payload);
    }

    private static int indexOfNewline(StringBuilder buffer) {
        for (int i = 0; i < buffer.length(); i++) {
            char c = buffer.charAt(i);
            if (c == '\n') {
                return i;
            }
            if (c == '\r') {
                if (i + 1 < buffer.length() && buffer.charAt(i + 1) == '\n') {
                    buffer.deleteCharAt(i + 1);
                }
                return i;
            }
        }
        return -1;
    }

    private record TailSession(AtomicBoolean running, Future<?> future) {
    }
}
