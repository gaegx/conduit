package com.diploma.platform.research.telemetry;

import java.time.Instant;
import java.util.UUID;

import com.diploma.platform.events.EventEnvelope;
import com.diploma.platform.events.EventType;
import com.diploma.platform.events.PipelineStageName;
import com.diploma.platform.research.messaging.FactPublisher;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
public class TelemetryLlmUsageRecorder implements LlmUsageRecorder {

    private static final Logger log = LoggerFactory.getLogger(TelemetryLlmUsageRecorder.class);

    private final FactPublisher factPublisher;
    private final ObjectMapper objectMapper;

    public TelemetryLlmUsageRecorder(FactPublisher factPublisher, ObjectMapper objectMapper) {
        this.factPublisher = factPublisher;
        this.objectMapper = objectMapper;
    }

    @Override
    public void record(LlmUsage usage) {
        if (usage == null) {
            return;
        }
        ResearchRunContext.Scope scope = ResearchRunContext.current();
        String connectorId = scope == null ? "" : scope.connectorId();
        String executionId = scope == null ? "" : scope.executionId();
        String versionId = scope == null ? "" : scope.versionId();
        if (executionId.isBlank()) {
            return;
        }

        try {
            factPublisher.publish(metric(
                    connectorId,
                    executionId,
                    versionId,
                    "llm.tokens",
                    "counter",
                    usage.totalTokens(),
                    usage,
                    true));
            factPublisher.publish(metric(
                    connectorId,
                    executionId,
                    versionId,
                    "llm.latency_ms",
                    "timing",
                    usage.latencyMs(),
                    usage,
                    false));
        } catch (RuntimeException e) {
            log.warn("Failed to publish LLM usage telemetry: {}", e.toString());
        }
    }

    private EventEnvelope metric(
            String connectorId,
            String executionId,
            String versionId,
            String name,
            String kind,
            double value,
            LlmUsage usage,
            boolean includeTokenTags) {
        ObjectNode payload = objectMapper.createObjectNode();
        payload.put("name", name);
        payload.put("kind", kind);
        payload.put("value", value);
        payload.put("source", "research");
        payload.put("latencyMs", usage.latencyMs());
        ObjectNode tags = payload.putObject("tags");
        tags.put("model", usage.model() == null ? "" : usage.model());
        tags.put("role", usage.role() == null ? "" : usage.role());
        if (includeTokenTags) {
            tags.put("prompt_tokens", String.valueOf(usage.promptTokens()));
            tags.put("completion_tokens", String.valueOf(usage.completionTokens()));
            tags.put("total_tokens", String.valueOf(usage.totalTokens()));
        }
        return new EventEnvelope(
                UUID.randomUUID().toString(),
                EventType.TELEMETRY_METRIC,
                connectorId,
                executionId,
                versionId,
                PipelineStageName.RESEARCH,
                Instant.now(),
                payload);
    }
}
