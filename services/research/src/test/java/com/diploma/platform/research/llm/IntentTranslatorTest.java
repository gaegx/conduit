package com.diploma.platform.research.llm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

class IntentTranslatorTest {

    @Test
    void translatesIntentIntoDocumentationLanguage() {
        List<String> prompts = new ArrayList<>();
        LlmClient llm = new LlmClient() {
            @Override
            public boolean enabled() {
                return true;
            }

            @Override
            public String complete(LlmRole role, String systemPrompt, String userMessage) {
                prompts.add(systemPrompt);
                assertTrue(userMessage.contains("последний курс евро и доллара"));
                assertTrue(userMessage.contains("Get exchange rates"));
                return "latest EUR USD exchange rate";
            }
        };

        String translated = new IntentTranslator(llm).toDocumentationLanguage(
                "последний курс евро и доллара",
                "Frankfurter EUR USD",
                "Frankfurter API. Get exchange rates. Get queryable history coverage.");

        assertEquals("latest EUR USD exchange rate", translated);
        assertEquals(1, prompts.size());
        assertTrue(prompts.getFirst().toLowerCase().contains("documentation language"));
    }

    @Test
    void keepsOriginalIntentWhenLlmIsDisabled() {
        String translated = new IntentTranslator(new DisabledLlmClient()).toDocumentationLanguage(
                "последний курс евро и доллара",
                "Frankfurter EUR USD",
                "Get exchange rates");

        assertEquals("последний курс евро и доллара", translated);
    }
}
