package com.diploma.platform.research.llm;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/**
 * Rewrites the user intent into the language of the API documentation before
 * operation selection and parameter resolution.
 */
@Component
public class IntentTranslator {

    private final LlmClient llmClient;
    private final String systemPrompt;

    public IntentTranslator(LlmClient llmClient) {
        this.llmClient = llmClient;
        this.systemPrompt = loadPrompt();
    }

    public String toDocumentationLanguage(String userIntent, String connectorName, String documentationSample) {
        if (userIntent == null || userIntent.isBlank() || llmClient == null || !llmClient.enabled()) {
            return userIntent;
        }
        try {
            String raw = llmClient.complete(
                    LlmRole.FAST,
                    systemPrompt,
                    """
                    connectorName:
                    %s

                    documentation:
                    %s

                    userIntent:
                    %s
                    """.formatted(
                            connectorName == null ? "" : connectorName,
                            documentationSample == null ? "" : documentationSample,
                            userIntent));
            String translated = stripFence(raw);
            return translated.isBlank() ? userIntent : translated;
        } catch (RuntimeException ex) {
            return userIntent;
        }
    }

    private static String stripFence(String raw) {
        if (raw == null) {
            return "";
        }
        String text = raw.trim();
        if (text.startsWith("```")) {
            int firstBreak = text.indexOf('\n');
            int lastFence = text.lastIndexOf("```");
            if (firstBreak > 0 && lastFence > firstBreak) {
                text = text.substring(firstBreak + 1, lastFence).trim();
            }
        }
        return text;
    }

    private static String loadPrompt() {
        try (InputStream in = new ClassPathResource("prompts/research/00-translate-intent.md").getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("Missing classpath prompt prompts/research/00-translate-intent.md", e);
        }
    }
}
