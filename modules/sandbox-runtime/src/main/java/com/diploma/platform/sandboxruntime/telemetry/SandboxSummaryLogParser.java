package com.diploma.platform.sandboxruntime.telemetry;

import java.util.Optional;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Extracts the last {@code {"type":"summary",...}} line from connector-runner logs.
 */
public final class SandboxSummaryLogParser {

    private final ObjectMapper objectMapper;

    public SandboxSummaryLogParser(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public Optional<SandboxRunSummary> parse(String logs) {
        if (logs == null || logs.isBlank()) {
            return Optional.empty();
        }
        SandboxRunSummary last = null;
        for (String rawLine : logs.split("\\R")) {
            Optional<SandboxRunSummary> parsed = parseLine(rawLine);
            if (parsed.isPresent()) {
                last = parsed.get();
            }
        }
        return Optional.ofNullable(last);
    }

    private Optional<SandboxRunSummary> parseLine(String rawLine) {
        if (rawLine == null) {
            return Optional.empty();
        }
        String line = rawLine.trim();
        if (line.isEmpty() || line.charAt(0) != '{') {
            return Optional.empty();
        }
        try {
            JsonNode node = objectMapper.readTree(line);
            if (!"summary".equals(node.path("type").asText(null))) {
                return Optional.empty();
            }
            if (!node.path("requests").isNumber()
                    || !node.path("successes").isNumber()
                    || !node.path("errors").isNumber()
                    || !node.path("successRatio").isNumber()
                    || !node.path("errorRate").isNumber()) {
                return Optional.empty();
            }
            return Optional.of(new SandboxRunSummary(
                    node.path("requests").asLong(),
                    node.path("successes").asLong(),
                    node.path("errors").asLong(),
                    node.path("successRatio").asDouble(),
                    node.path("errorRate").asDouble()));
        } catch (Exception ex) {
            return Optional.empty();
        }
    }
}
