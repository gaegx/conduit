package com.diploma.platform.research.llm;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
public class DocsExtractor {

    private final LlmClient llmClient;
    private final ObjectMapper objectMapper;
    private final IntentTranslator intentTranslator;
    private final String systemPrompt;

    public DocsExtractor(LlmClient llmClient, ObjectMapper objectMapper) {
        this.llmClient = llmClient;
        this.objectMapper = objectMapper;
        this.intentTranslator = new IntentTranslator(llmClient);
        this.systemPrompt = loadPrompt();
    }

    public ObjectNode extract(String docsText, String userIntent) {
        if (!llmClient.enabled()) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "docsText/sourceUrl requires LLM; enable app.llm.enabled or pass openapiInline");
        }
        String translatedIntent = intentTranslator.toDocumentationLanguage(userIntent, null, docsText);
        String userMessage = """
                userIntent:
                %s

                documentation:
                %s
                """.formatted(
                translatedIntent == null ? "" : translatedIntent,
                docsText);
        String raw = llmClient.complete(LlmRole.EXTRACT, systemPrompt, userMessage);
        String json = stripCodeFence(raw);
        try {
            JsonNode tree = objectMapper.readTree(json);
            if (!(tree instanceof ObjectNode objectNode)) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "LLM ApiModel must be a JSON object");
            }
            return objectNode;
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "LLM returned invalid ApiModel JSON");
        }
    }

    private static String stripCodeFence(String raw) {
        String trimmed = raw.trim();
        if (trimmed.startsWith("```")) {
            int firstNl = trimmed.indexOf('\n');
            int lastFence = trimmed.lastIndexOf("```");
            if (firstNl > 0 && lastFence > firstNl) {
                return trimmed.substring(firstNl + 1, lastFence).trim();
            }
        }
        return trimmed;
    }

    private static String loadPrompt() {
        try (InputStream in = new ClassPathResource("prompts/research/03-docs-extract.md").getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("Missing classpath prompt prompts/research/03-docs-extract.md", e);
        }
    }
}
