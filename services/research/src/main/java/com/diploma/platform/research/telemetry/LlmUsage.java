package com.diploma.platform.research.telemetry;

public record LlmUsage(
        String model,
        String role,
        int promptTokens,
        int completionTokens,
        int totalTokens,
        long latencyMs) {
}
