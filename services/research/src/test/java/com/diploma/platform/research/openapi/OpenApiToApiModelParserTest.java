package com.diploma.platform.research.openapi;

import java.nio.charset.StandardCharsets;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OpenApiToApiModelParserTest {

    private final ObjectMapper jsonMapper = new ObjectMapper();
    private final OpenApiToApiModelParser parser = new OpenApiToApiModelParser(jsonMapper);

    @Test
    void parsesOpenWeatherFixture() throws Exception {
        String openapi = new ClassPathResource("fixtures/openweather-current.yaml")
                .getContentAsString(StandardCharsets.UTF_8);

        ObjectNode model = parser.parse(openapi);

        assertEquals("https://api.openweathermap.org", model.path("api").path("baseUrl").asText());
        assertTrue(model.path("api").path("title").asText().contains("OpenWeather"));
        assertEquals(1, model.path("authSchemes").size());
        assertEquals("apiKey", model.path("authSchemes").path(0).path("type").asText());
        assertEquals("appid", model.path("authSchemes").path(0).path("name").asText());

        JsonNode operation = model.path("operations").path(0);
        assertEquals("getCurrentWeather", operation.path("id").asText());
        assertEquals("GET", operation.path("method").asText());
        assertEquals("/data/2.5/weather", operation.path("path").asText());
        assertEquals("polling", operation.path("connectorCandidate").asText());
        assertTrue(operation.path("parameters").isArray());
        assertTrue(operation.path("parameters").size() >= 5);
        assertTrue(operation.path("responseSchema").path("properties").has("main"));
    }

    @Test
    void parsesJsonRequestBodyFieldsAsBodyParameters() {
        String openapi = """
                openapi: 3.0.0
                info:
                  title: Echo
                  version: "1"
                servers:
                  - url: https://postman-echo.com
                paths:
                  /post:
                    post:
                      operationId: echoPost
                      requestBody:
                        required: true
                        content:
                          application/json:
                            schema:
                              type: object
                              required: [message]
                              properties:
                                message:
                                  type: string
                      responses:
                        "200":
                          description: ok
                """;

        ObjectNode model = parser.parse(openapi);
        JsonNode parameters = model.path("operations").path(0).path("parameters");
        assertEquals(1, parameters.size());
        assertEquals("message", parameters.path(0).path("name").asText());
        assertEquals("body", parameters.path(0).path("in").asText());
        assertTrue(parameters.path(0).path("required").asBoolean());
    }

    @Test
    void usesPathLevelServersWhenRootServersAreMissing() {
        String openapi = """
                openapi: 3.1.0
                info:
                  title: Open-Meteo Weather Forecast API
                  version: "1"
                paths:
                  /v1/forecast:
                    servers:
                      - url: https://api.open-meteo.com
                    get:
                      summary: Open-Meteo Weather Forecast API
                      responses:
                        "200":
                          description: ok
                """;

        ObjectNode model = parser.parse(openapi);

        assertEquals("https://api.open-meteo.com", model.path("api").path("baseUrl").asText());
        assertEquals("https://api.open-meteo.com", model.path("operations").path(0).path("serverUrl").asText());
    }
}
