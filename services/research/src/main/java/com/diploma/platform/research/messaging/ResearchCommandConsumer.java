package com.diploma.platform.research.messaging;

import java.time.Instant;
import java.util.UUID;

import com.diploma.platform.research.api.StudyRequest;
import com.diploma.platform.research.ResearchOrchestrator;
import com.diploma.platform.research.ResearchResult;
import com.diploma.platform.research.ResearchStatus;
import com.diploma.platform.research.telemetry.ResearchRunContext;
import com.diploma.platform.events.EventEnvelope;
import com.diploma.platform.events.EventType;
import com.diploma.platform.events.PipelineStageName;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Handles {@link EventType#RESEARCH_START} from platform.commands and emits research.finished.
 */
@Component
public class ResearchCommandConsumer {

    private static final Logger log = LoggerFactory.getLogger(ResearchCommandConsumer.class);
    private static final int INLINE_YAML_MAX_CHARS = 256 * 1024;

    private final ResearchOrchestrator researchOrchestrator;
    private final FactPublisher factPublisher;
    private final ObjectMapper objectMapper;

    public ResearchCommandConsumer(
            ResearchOrchestrator researchOrchestrator,
            FactPublisher factPublisher,
            ObjectMapper objectMapper) {
        this.researchOrchestrator = researchOrchestrator;
        this.factPublisher = factPublisher;
        this.objectMapper = objectMapper;
    }

    public void onMessage(EventEnvelope command) {
        if (command.type() != EventType.RESEARCH_START) {
            return;
        }
        try {
            StudyRequest request = toStudyRequest(command.payload());
            int round = command.payload().path("round").asInt(0);
            ResearchResult[] holder = new ResearchResult[1];
            ResearchRunContext.run(
                    command.connectorId(),
                    command.executionId(),
                    command.versionId(),
                    () -> holder[0] = researchOrchestrator.run(request));
            factPublisher.publish(finishedEnvelope(command, toFinishedPayload(holder[0], round)));
        } catch (RuntimeException e) {
            log.error("research.start failed executionId={}", command.executionId(), e);
            ObjectNode errorPayload = objectMapper.createObjectNode();
            errorPayload.put("status", ResearchStatus.FAILED.name());
            errorPayload.put("round", command.payload().path("round").asInt(0));
            errorPayload.putNull("resultUri");
            errorPayload.putArray("warnings");
            errorPayload.put("confidence", 0.0);
            errorPayload.putArray("selectedOperationIds");
            ObjectNode error = errorPayload.putObject("error");
            error.put("code", "INTERNAL");
            error.put("message", e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
            error.put("retriable", true);
            factPublisher.publish(finishedEnvelope(command, errorPayload));
        }
    }

    StudyRequest toStudyRequest(JsonNode payload) {
        JsonNode input = payload == null ? null : payload.get("input");
        if (input == null || input.isNull() || input.isMissingNode()) {
            input = payload;
        }
        if (input == null || input.isNull() || input.isMissingNode()) {
            throw new IllegalArgumentException("research.start payload.input is required");
        }
        return objectMapper.convertValue(input, StudyRequest.class);
    }

    ObjectNode toFinishedPayload(ResearchResult result, int round) {
        ObjectNode payload = objectMapper.createObjectNode();
        payload.put("status", result.status().name());
        payload.put("round", round);
        payload.putNull("resultUri");
        payload.putNull("apiModelDigest");
        payload.putNull("manifestDigest");

        if (result.apiModel() != null
                && objectMapper.valueToTree(result.apiModel()).toString().length() < INLINE_YAML_MAX_CHARS) {
            payload.set("apiModel", result.apiModel());
            payload.put("apiModelDigest", sha256Utf8(objectMapper.valueToTree(result.apiModel()).toString()));
        } else {
            payload.putNull("apiModel");
        }

        if (result.manifestYaml() != null && result.manifestYaml().length() < INLINE_YAML_MAX_CHARS) {
            payload.put("manifestYaml", result.manifestYaml());
            payload.put("manifestDigest", sha256Utf8(result.manifestYaml()));
            if (result.status() == ResearchStatus.SUCCESS) {
                payload.put("resultUri", "inline://research/manifest");
            }
        } else {
            payload.putNull("manifestYaml");
        }

        if (result.questions() != null && !result.questions().isEmpty()) {
            payload.set("questions", objectMapper.valueToTree(result.questions()));
        } else {
            payload.putNull("questions");
        }

        ArrayNode warnings = payload.putArray("warnings");
        for (String warning : result.warnings()) {
            warnings.add(warning);
        }
        payload.put("confidence", result.confidence());
        ArrayNode selected = payload.putArray("selectedOperationIds");
        for (String id : result.selectedOperationIds()) {
            selected.add(id);
        }

        if (result.status() == ResearchStatus.FAILED) {
            ObjectNode error = payload.putObject("error");
            error.put("code", result.errorCode() == null ? "INTERNAL" : result.errorCode());
            error.put("message", result.errorMessage() == null ? "Research failed" : result.errorMessage());
            error.put("retriable", !"INPUT_INVALID".equals(result.errorCode()));
        } else {
            payload.putNull("error");
        }
        return payload;
    }

    private EventEnvelope finishedEnvelope(EventEnvelope command, ObjectNode payload) {
        return new EventEnvelope(
                UUID.randomUUID().toString(),
                EventType.RESEARCH_FINISHED,
                command.connectorId(),
                command.executionId(),
                command.versionId(),
                PipelineStageName.RESEARCH,
                Instant.now(),
                payload);
    }

    private static String sha256Utf8(String text) {
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return "sha256:" + java.util.HexFormat.of().formatHex(digest);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }
}
