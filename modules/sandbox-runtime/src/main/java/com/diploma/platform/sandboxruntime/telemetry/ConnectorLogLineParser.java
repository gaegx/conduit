package com.diploma.platform.sandboxruntime.telemetry;

import java.util.Optional;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Parses connector-runner stdout JSON lines ({@code type=event|metric|status}).
 */
public final class ConnectorLogLineParser {

    private final ObjectMapper objectMapper;

    public ConnectorLogLineParser(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public Optional<ParsedLine> parse(String rawLine) {
        if (rawLine == null) {
            return Optional.empty();
        }
        String line = rawLine.trim();
        if (line.isEmpty() || line.charAt(0) != '{') {
            return Optional.empty();
        }
        try {
            JsonNode node = objectMapper.readTree(line);
            String type = node.path("type").asText(null);
            if (type == null) {
                return Optional.empty();
            }
            return switch (type) {
                case "event", "metric", "status" -> Optional.of(new ParsedLine(type, node));
                default -> Optional.empty();
            };
        } catch (Exception ex) {
            return Optional.empty();
        }
    }

    public record ParsedLine(String type, JsonNode body) {
    }
}
