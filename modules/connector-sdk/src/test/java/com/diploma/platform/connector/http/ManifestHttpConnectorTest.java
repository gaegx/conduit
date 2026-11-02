package com.diploma.platform.connector.http;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.junit.jupiter.api.Test;

class ManifestHttpConnectorTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void parsesDurations() {
        assertThat(ManifestHttpConnector.parseDuration("60s")).isEqualTo(Duration.ofSeconds(60));
        assertThat(ManifestHttpConnector.parseDuration("5m")).isEqualTo(Duration.ofMinutes(5));
        assertThat(ManifestHttpConnector.parseDuration("1h")).isEqualTo(Duration.ofHours(1));
    }

    @Test
    void readsNestedJsonPath() {
        ObjectNode root = mapper.createObjectNode();
        ObjectNode main = root.putObject("main");
        main.put("temp", 15.2);
        ArrayNode weather = root.putArray("weather");
        weather.addObject().put("main", "Clear");

        assertThat(ManifestHttpConnector.readJsonPath(root, "$.main.temp").asDouble()).isEqualTo(15.2);
        assertThat(ManifestHttpConnector.readJsonPath(root, "$.weather[0].main").asText()).isEqualTo("Clear");
    }
}
