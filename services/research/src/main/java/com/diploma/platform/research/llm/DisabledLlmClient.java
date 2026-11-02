package com.diploma.platform.research.llm;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
@ConditionalOnProperty(prefix = "app.llm", name = "enabled", havingValue = "false", matchIfMissing = true)
public class DisabledLlmClient implements LlmClient {

    @Override
    public boolean enabled() {
        return false;
    }

    @Override
    public String complete(LlmRole role, String systemPrompt, String userMessage) {
        throw new ResponseStatusException(
                HttpStatus.SERVICE_UNAVAILABLE,
                "LLM is disabled; provide openapiInline/openapiUrl or enable app.llm.enabled with APP_LLM_API_KEY (OpenRouter)");
    }
}
