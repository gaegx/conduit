package com.diploma.platform.research.llm;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.diploma.platform.research.telemetry.LlmUsage;
import com.diploma.platform.research.telemetry.LlmUsageRecorder;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

/**
 * OpenAI-compatible chat client — product default is OpenRouter
 * ({@code https://openrouter.ai/api/v1}).
 */
@Component
@ConditionalOnProperty(prefix = "app.llm", name = "enabled", havingValue = "true")
public class OpenAiCompatibleLlmClient implements LlmClient {

    private final LlmProperties properties;
    private final ObjectMapper objectMapper;
    private final RestClient restClient;
    private final LlmUsageRecorder usageRecorder;

    public OpenAiCompatibleLlmClient(
            LlmProperties properties,
            ObjectMapper objectMapper,
            LlmUsageRecorder usageRecorder) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.usageRecorder = usageRecorder;
        this.restClient = RestClient.builder()
                .baseUrl(trimTrailingSlash(properties.getBaseUrl()))
                .build();
    }

    @Override
    public boolean enabled() {
        return properties.isEnabled()
                && properties.getApiKey() != null
                && !properties.getApiKey().isBlank();
    }

    @Override
    public String complete(LlmRole role, String systemPrompt, String userMessage) {
        if (!enabled()) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "LLM enabled but APP_LLM_API_KEY is empty");
        }
        LlmRole effectiveRole = role == null ? LlmRole.FAST : role;
        String model = properties.resolveModel(effectiveRole);
        Map<String, Object> body = new HashMap<>();
        body.put("model", model);
        body.put("temperature", 0);
        body.put("messages", List.of(
                Map.of("role", "system", "content", systemPrompt),
                Map.of("role", "user", "content", userMessage)));
        long started = System.currentTimeMillis();
        try {
            var request = restClient.post()
                    .uri("/chat/completions")
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("Authorization", "Bearer " + properties.getApiKey());
            if (properties.getHttpReferer() != null && !properties.getHttpReferer().isBlank()) {
                request = request.header("HTTP-Referer", properties.getHttpReferer());
            }
            if (properties.getAppTitle() != null && !properties.getAppTitle().isBlank()) {
                request = request.header("X-Title", properties.getAppTitle());
            }
            String response = request
                    .body(body)
                    .retrieve()
                    .body(String.class);
            long latencyMs = System.currentTimeMillis() - started;
            JsonNode tree = objectMapper.readTree(response);
            String content = tree.path("choices").path(0).path("message").path("content").asText(null);
            if (content == null || content.isBlank()) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "LLM returned empty content");
            }
            recordUsage(tree, model, effectiveRole, latencyMs);
            return content.trim();
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "LLM request failed: " + e.getMessage());
        }
    }

    private void recordUsage(JsonNode tree, String model, LlmRole role, long latencyMs) {
        JsonNode usage = tree.path("usage");
        int prompt = firstInt(usage, "prompt_tokens", "promptTokens");
        int completion = firstInt(usage, "completion_tokens", "completionTokens");
        int total = firstInt(usage, "total_tokens", "totalTokens");
        if (total <= 0) {
            total = Math.max(0, prompt) + Math.max(0, completion);
        }
        usageRecorder.record(new LlmUsage(
                model,
                role.name(),
                Math.max(0, prompt),
                Math.max(0, completion),
                Math.max(0, total),
                latencyMs));
    }

    private static int firstInt(JsonNode node, String... fields) {
        for (String field : fields) {
            JsonNode value = node.get(field);
            if (value != null && value.isNumber()) {
                return value.asInt();
            }
        }
        return 0;
    }

    private static String trimTrailingSlash(String url) {
        if (url == null || url.isBlank()) {
            return "https://openrouter.ai/api/v1";
        }
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
