package com.diploma.platform.platformapi.connector;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class ManifestValidatorTest {

    private final ManifestValidator validator = new ManifestValidator();
    private ObjectMapper yamlMapper;
    private ObjectMapper jsonMapper;

    @BeforeEach
    void setUp() {
        yamlMapper = new ObjectMapper(new YAMLFactory());
        jsonMapper = new ObjectMapper();
    }

    @Test
    void acceptsOpenWeatherV1Yaml() throws Exception {
        String yaml = """
                apiVersion: connector.diploma/v1
                kind: Connector
                metadata:
                  id: openweather-current
                  name: OpenWeather Current
                  version: "1"
                spec:
                  transport: http
                  source:
                    method: GET
                    url: https://api.openweathermap.org/data/2.5/weather
                    query:
                      q: "{{params.city}}"
                      appid: "{{secrets.OPENWEATHER_API_KEY}}"
                  auth:
                    type: apiKey
                    in: query
                    name: appid
                    secretRef: OPENWEATHER_API_KEY
                  polling:
                    interval: 60s
                  output:
                    topic: connectors.weather.current
                """;
        assertThatCode(() -> validator.validate(yamlMapper.readTree(yaml))).doesNotThrowAnyException();
    }

    @Test
    void rejectsMissingPollingInterval() throws Exception {
        ObjectNode root = (ObjectNode) yamlMapper.readTree("""
                apiVersion: connector.diploma/v1
                kind: Connector
                metadata:
                  id: sample
                  name: Sample
                  version: "1"
                spec:
                  transport: http
                  source:
                    method: GET
                    url: https://example.com/x
                  auth:
                    type: none
                  polling: {}
                  output:
                    topic: t
                """);
        assertThatThrownBy(() -> validator.validate(root))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("polling.interval");
    }

    @Test
    void rejectsPlaintextApiKey() throws Exception {
        String yaml = """
                apiVersion: connector.diploma/v1
                kind: Connector
                metadata:
                  id: sample
                  name: Sample
                  version: "1"
                spec:
                  transport: http
                  source:
                    method: GET
                    url: https://example.com/x
                    query:
                      appid: abcdefghijklmnopqrstuvwxyz012345
                  auth:
                    type: apiKey
                    in: query
                    name: appid
                    secretRef: KEY
                  polling:
                    interval: 60s
                  output:
                    topic: t
                """;
        assertThatThrownBy(() -> validator.validate(yamlMapper.readTree(yaml)))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("plaintext");
    }

    @Test
    void acceptsLegacyFlatJson() throws Exception {
        ObjectNode legacy = jsonMapper.createObjectNode();
        legacy.put("id", "echo-rest");
        legacy.put("transport", "http");
        assertThatCode(() -> validator.validate(legacy)).doesNotThrowAnyException();
    }

    @Test
    void rejectsLegacyUnsupportedTransport() throws Exception {
        ObjectNode legacy = jsonMapper.createObjectNode();
        legacy.put("transport", "ftp");
        assertThatThrownBy(() -> validator.validate(legacy))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("Unsupported manifest transport");
    }
}
