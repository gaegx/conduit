package com.diploma.platform.platformapi.pipeline;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;

import org.springframework.stereotype.Component;

/**
 * Critic for AI_REVIEW. Fails closed on structural problems that would make sandbox unsafe or meaningless.
 */
@Component
public class ManifestReviewer {

    private static final Set<String> TRANSPORTS = Set.of("http", "websocket", "webhook");

    public ReviewResult review(JsonNode manifest) {
        List<String> findings = new ArrayList<>();
        if (manifest == null || !manifest.isObject()) {
            findings.add("manifest is missing");
            return ReviewResult.fail(findings);
        }
        JsonNode spec = manifest.path("spec");
        if (!spec.isObject()) {
            String legacyTransport = manifest.path("transport").asText("http");
            if (!TRANSPORTS.contains(legacyTransport)) {
                findings.add("transport must be http, websocket, or webhook");
            }
            return findings.isEmpty() ? ReviewResult.pass() : ReviewResult.fail(findings);
        }
        String transport = spec.path("transport").asText("");
        if (!TRANSPORTS.contains(transport)) {
            findings.add("transport must be http, websocket, or webhook");
        }
        if (spec.path("output").path("topic").asText("").isBlank()) {
            findings.add("output.topic is required");
        }
        JsonNode auth = spec.path("auth");
        String authType = auth.path("type").asText("none");
        if (!"none".equals(authType) && auth.path("secretRef").asText("").isBlank()) {
            findings.add("auth.secretRef is required when auth is enabled");
        }
        JsonNode quality = spec.path("quality");
        checkRatio(quality, "minSuccessRatio", findings);
        checkRatio(quality, "maxErrorRate", findings);
        if ("http".equals(transport) && spec.path("source").path("url").asText("").isBlank()) {
            findings.add("http source.url is required");
        }
        if ("websocket".equals(transport) && !spec.path("source").path("subscribe").isObject()) {
            findings.add("websocket subscribe is required");
        }
        return findings.isEmpty() ? ReviewResult.pass() : ReviewResult.fail(findings);
    }

    private static void checkRatio(JsonNode quality, String field, List<String> findings) {
        if (quality == null || !quality.has(field) || quality.get(field).isNull()) {
            return;
        }
        if (!quality.get(field).isNumber()) {
            findings.add(field + " must be a number");
            return;
        }
        double value = quality.get(field).asDouble();
        if (value < 0.0 || value > 1.0) {
            findings.add(field + " must be between 0 and 1");
        }
    }

    public record ReviewResult(boolean passed, List<String> findings) {
        static ReviewResult pass() {
            return new ReviewResult(true, List.of());
        }

        static ReviewResult fail(List<String> findings) {
            return new ReviewResult(false, List.copyOf(findings));
        }
    }
}
