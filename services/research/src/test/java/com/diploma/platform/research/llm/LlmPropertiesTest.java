package com.diploma.platform.research.llm;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class LlmPropertiesTest {

    @Test
    void defaultResearchModelsAreDeepSeek() {
        LlmProperties properties = new LlmProperties();

        assertThat(properties.resolveModel(LlmRole.FAST)).isEqualTo("deepseek/deepseek-v4.1-flash");
        assertThat(properties.resolveModel(LlmRole.EXTRACT)).isEqualTo("deepseek/deepseek-v4.1-flash");
        assertThat(properties.resolveModel(LlmRole.CRITIC)).isEqualTo("deepseek/deepseek-v4.1-flash");
    }
}
