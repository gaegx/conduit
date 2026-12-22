package com.diploma.platform.research;

import java.util.HashMap;
import java.util.Map;

import com.diploma.platform.research.api.StudyRequest;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.springframework.stereotype.Component;

/**
 * Merges structured questionnaire answers into effective Research input / ApiModel patches.
 */
@Component
public class AnswerApplier {

    public EffectiveInput apply(StudyRequest request) {
        Map<String, ResearchAnswer> answers = request.answers() == null ? Map.of() : request.answers();

        String transportHint = request.transportHint();
        String pollingIntervalHint = request.pollingIntervalHint();
        String selectedOperationId = request.selectedOperationId();
        String userIntent = request.userIntent();
        String openapiUrl = request.openapiUrl();
        Map<String, String> credentials = request.credentialsHints() == null
                ? new HashMap<>()
                : new HashMap<>(request.credentialsHints());
        Map<String, String> params = request.paramsHints() == null
                ? new HashMap<>()
                : new HashMap<>(request.paramsHints());
        String baseUrlOverride = null;
        String wssUrlOverride = null;

        for (Map.Entry<String, ResearchAnswer> entry : answers.entrySet()) {
            ResearchAnswer answer = entry.getValue();
            if (answer == null || answer.value() == null || answer.value().isBlank()) {
                continue;
            }
            String value = answer.value().trim();
            // Prefer target field encoded in question id conventions via value map keys from client:
            // clients should send answers keyed by question id; we also accept field names as keys.
            String key = entry.getKey();
            if ("transportHint".equals(key) || key.contains("transport")) {
                transportHint = value;
            } else if ("pollingIntervalHint".equals(key) || key.contains("polling_interval") || key.contains("polling")) {
                pollingIntervalHint = value;
            } else if ("selectedOperationId".equals(key) || key.contains("operation")) {
                selectedOperationId = value;
            } else if ("credentialsHints.secretRef".equals(key) || key.contains("secret") || key.contains("auth_secret")) {
                credentials.put("secretRef", value);
            } else if ("api.baseUrl".equals(key) || key.contains("base_url")) {
                baseUrlOverride = value;
            } else if ("wssUrl".equals(key) || key.contains("wss")) {
                wssUrlOverride = value;
            } else if ("userIntent".equals(key) || key.contains("low_confidence") || key.contains("critic")) {
                userIntent = value;
            } else if ("openapiUrl".equals(key) || key.contains("source_ambiguous")) {
                openapiUrl = value;
            } else if (key.startsWith("paramsHints.")) {
                params.put(key.substring("paramsHints.".length()), value);
            }
        }

        return new EffectiveInput(
                transportHint,
                pollingIntervalHint,
                selectedOperationId,
                userIntent,
                openapiUrl,
                Map.copyOf(credentials),
                Map.copyOf(params),
                baseUrlOverride,
                wssUrlOverride);
    }

    public void patchApiModel(ObjectNode apiModel, EffectiveInput input) {
        if (apiModel == null) {
            return;
        }
        if (input.baseUrlOverride() != null) {
            ObjectNode api = apiModel.with("api");
            api.put("baseUrl", input.baseUrlOverride());
        }
        if (input.wssUrlOverride() != null && apiModel.path("operations").isArray()
                && !apiModel.path("operations").isEmpty()) {
            // annotate first selected-looking websocket op later in orchestrator; here set api.baseUrl if wss
            if (input.wssUrlOverride().startsWith("wss://") || input.wssUrlOverride().startsWith("ws://")) {
                ObjectNode api = apiModel.with("api");
                if (!api.hasNonNull("baseUrl") || api.path("baseUrl").asText("").isBlank()) {
                    api.put("baseUrl", input.wssUrlOverride());
                }
            }
        }
    }

    public record EffectiveInput(
            String transportHint,
            String pollingIntervalHint,
            String selectedOperationId,
            String userIntent,
            String openapiUrl,
            Map<String, String> credentialsHints,
            Map<String, String> paramsHints,
            String baseUrlOverride,
            String wssUrlOverride
    ) {
    }
}
