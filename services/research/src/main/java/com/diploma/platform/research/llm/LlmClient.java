package com.diploma.platform.research.llm;

public interface LlmClient {

    boolean enabled();

    /** Uses {@link LlmRole#FAST} (legacy default). */
    default String complete(String systemPrompt, String userMessage) {
        return complete(LlmRole.FAST, systemPrompt, userMessage);
    }

    String complete(LlmRole role, String systemPrompt, String userMessage);
}
