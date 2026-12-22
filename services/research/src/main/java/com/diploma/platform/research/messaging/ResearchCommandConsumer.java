package com.diploma.platform.research.messaging;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;

import com.diploma.platform.research.api.StudyRequest;
import com.diploma.platform.research.artifact.ResearchPackStore;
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
    private final ResearchPackStore researchPackStore;

    public ResearchCommandConsumer(
            ResearchOrchestrator researchOrchestrator,
            FactPublisher factPublisher,
            ObjectMapper objectMapper,
            ResearchPackStore researchPackStore) {
        this.researchOrchestrator = researchOrchestrator;
        this.factPublisher = factPublisher;
        this.objectMapper = objectMapper;
        this.researchPackStore = researchPackStore;
    }

    public void onMessage(EventEnvelope command) {
        if (command.type() != EventType.RESEARCH_START) {
            return;
        }
        try {
            loadPriorPack(command.payload());
            StudyRequest request = toStudyRequest(command.payload());
            int round = command.payload().path("round").asInt(0);
            ResearchResult[] holder = new ResearchResult[1];
            ResearchRunContext.run(
                    command.connectorId(),
                    command.executionId(),
                    command.versionId(),
                    () -> holder[0] = researchOrchestrator.run(request));
            factPublisher.publish(finishedEnvelope(
                    command,
                    toFinishedPayload(holder[0], round, command.connectorId(), command.executionId())));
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

    ObjectNode toFinishedPayload(ResearchResult result, int round, String connectorId, String executionId) {
        ObjectNode payload = objectMapper.createObjectNode();
        payload.put("status", result.status().name());
        payload.put("round", round);
        payload.putNull("resultUri");
        payload.putNull("apiModelDigest");
        payload.putNull("manifestDigest");

        String apiModelDigest = null;
        String manifestDigest = null;

        if (result.apiModel() != null
                && objectMapper.valueToTree(result.apiModel()).toString().length() < INLINE_YAML_MAX_CHARS) {
            payload.set("apiModel", result.apiModel());
            apiModelDigest = sha256Utf8(objectMapper.valueToTree(result.apiModel()).toString());
            payload.put("apiModelDigest", apiModelDigest);
        } else {
            payload.putNull("apiModel");
            if (result.apiModel() != null) {
                apiModelDigest = sha256Utf8(objectMapper.valueToTree(result.apiModel()).toString());
                payload.put("apiModelDigest", apiModelDigest);
            }
        }

        if (result.manifestYaml() != null && result.manifestYaml().length() < INLINE_YAML_MAX_CHARS) {
            payload.put("manifestYaml", result.manifestYaml());
            manifestDigest = sha256Utf8(result.manifestYaml());
            payload.put("manifestDigest", manifestDigest);
        } else {
            payload.putNull("manifestYaml");
            if (result.manifestYaml() != null) {
                manifestDigest = sha256Utf8(result.manifestYaml());
                payload.put("manifestDigest", manifestDigest);
            }
        }

        if (result.questions() != null && !result.questions().isEmpty()) {
            payload.set("questions", objectMapper.valueToTree(result.questions()));
        } else {
            payload.putNull("questions");
        }

        if (result.paramsHints() != null && !result.paramsHints().isEmpty()) {
            payload.set("paramsHints", objectMapper.valueToTree(result.paramsHints()));
        } else {
            payload.putNull("paramsHints");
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

        String resultUri = persistPack(result, connectorId, executionId, apiModelDigest, manifestDigest, payload);
        payload.put("resultUri", resultUri);
        return payload;
    }

    private String persistPack(
            ResearchResult result,
            String connectorId,
            String executionId,
            String apiModelDigest,
            String manifestDigest,
            ObjectNode finishedPayload) {
        ObjectNode pack = objectMapper.createObjectNode();
        pack.put("status", result.status().name());
        if (result.apiModel() != null) {
            pack.set("apiModel", result.apiModel());
        } else {
            pack.putNull("apiModel");
        }
        if (result.manifestYaml() != null) {
            pack.put("manifestYaml", result.manifestYaml());
        } else {
            pack.putNull("manifestYaml");
        }
        if (result.questions() != null && !result.questions().isEmpty()) {
            pack.set("questions", objectMapper.valueToTree(result.questions()));
        } else {
            pack.putNull("questions");
        }
        pack.set("warnings", finishedPayload.get("warnings"));
        pack.put("confidence", result.confidence());
        pack.set("selectedOperationIds", finishedPayload.get("selectedOperationIds"));
        if (apiModelDigest != null) {
            pack.put("apiModelDigest", apiModelDigest);
        } else {
            pack.putNull("apiModelDigest");
        }
        if (manifestDigest != null) {
            pack.put("manifestDigest", manifestDigest);
        } else {
            pack.putNull("manifestDigest");
        }
        try {
            byte[] bytes = objectMapper.writeValueAsBytes(pack);
            return researchPackStore.putPack(connectorId, executionId, bytes);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to persist research pack: " + e.getMessage(), e);
        }
    }

    private void loadPriorPack(JsonNode payload) {
        JsonNode input = payload == null ? null : payload.get("input");
        if (input == null || input.isNull() || input.isMissingNode()) {
            input = payload;
        }
        if (input == null || input.isNull() || input.isMissingNode()) {
            return;
        }
        String priorResultUri = textOrNull(input, "priorResultUri");
        if (priorResultUri == null) {
            return;
        }
        try {
            byte[] pack = researchPackStore.getPack(priorResultUri);
            JsonNode prior = objectMapper.readTree(pack);
            log.info(
                    "Loaded prior research pack status={} from {}",
                    prior.path("status").asText("unknown"),
                    priorResultUri);
        } catch (Exception e) {
            log.warn("priorResultUri {} unavailable: {}", priorResultUri, e.getMessage());
        }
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

    private static String textOrNull(JsonNode node, String field) {
        if (node == null || !node.has(field) || node.get(field).isNull()) {
            return null;
        }
        String value = node.get(field).asText();
        return value == null || value.isBlank() ? null : value;
    }

    private static String sha256Utf8(String text) {
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8));
            return "sha256:" + java.util.HexFormat.of().formatHex(digest);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }
}
