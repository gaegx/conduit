package com.diploma.platform.sandboxruntime.telemetry;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;

import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Test;

class SandboxSummaryLogParserTest {

    private final SandboxSummaryLogParser parser = new SandboxSummaryLogParser(new ObjectMapper());

    @Test
    void parsesLastSummaryLineFromMixedLogs() {
        String logs = """
                {"type":"event","eventType":"TEST"}
                {"type":"metric","kind":"count","name":"connector.errors"}
                {"type":"summary","requests":4,"successes":3,"errors":1,"successRatio":0.75,"errorRate":0.25}
                {"type":"status","status":"STOPPED"}
                """;

        Optional<SandboxRunSummary> summary = parser.parse(logs);

        assertThat(summary).isPresent();
        assertThat(summary.get().requests()).isEqualTo(4);
        assertThat(summary.get().successes()).isEqualTo(3);
        assertThat(summary.get().errors()).isEqualTo(1);
        assertThat(summary.get().successRatio()).isEqualTo(0.75);
        assertThat(summary.get().errorRate()).isEqualTo(0.25);
    }

    @Test
    void returnsEmptyWhenLogsHaveNoSummary() {
        assertThat(parser.parse(null)).isEmpty();
        assertThat(parser.parse("")).isEmpty();
        assertThat(parser.parse("{\"type\":\"event\"}\nplain text")).isEmpty();
    }

    @Test
    void ignoresMalformedSummaryLines() {
        String logs = """
                {"type":"summary","requests":"nope"}
                not-json
                """;
        assertThat(parser.parse(logs)).isEmpty();
    }
}
