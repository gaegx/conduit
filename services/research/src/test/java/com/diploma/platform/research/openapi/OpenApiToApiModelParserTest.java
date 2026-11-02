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
        assertEquals(401, operation.path("errorCodes").path(0).path("httpStatus").asInt());
    }
}
