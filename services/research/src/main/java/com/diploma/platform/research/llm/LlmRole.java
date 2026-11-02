package com.diploma.platform.research.llm;

/**
 * Research LLM roles routed via OpenRouter model ids.
 */
public enum LlmRole {
    /** classify, discover hints, QuestionBuilder */
    FAST,
    /** HTML/NL → ApiModel */
    EXTRACT,
    /** semantic critic after schema checks */
    CRITIC
}
