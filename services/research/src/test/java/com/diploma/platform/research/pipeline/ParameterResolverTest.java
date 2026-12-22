package com.diploma.platform.research.pipeline;

import java.util.Map;

import com.diploma.platform.research.llm.DisabledLlmClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

class ParameterResolverTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void keepsExplicitHints() {
        ParameterResolver resolver = resolver(url -> {
            throw new AssertionError("geocoding should not run when coordinates are already known");
        });

        Map<String, String> resolved = resolver.resolve(
                model(),
                operation(),
                "current weather",
                "Open-Meteo Moscow",
                Map.of("latitude", "1.5", "longitude", "2.5"));

        assertEquals("1.5", resolved.get("latitude"));
        assertEquals("2.5", resolved.get("longitude"));
    }

    @Test
    void geocodesPlaceFromConnectorName() {
        ParameterResolver resolver = resolver(url -> {
            if (!url.contains("geocoding-api.open-meteo.com") || !url.contains("Moscow")) {
                throw new AssertionError(url);
            }
            return "{\"results\":[{\"latitude\":55.75,\"longitude\":37.62}]}";
        });

        Map<String, String> resolved = resolver.resolve(
                model(),
                operation(),
                "Current weather forecast every 30 seconds",
                "Open-Meteo Moscow",
                Map.of());

        assertEquals("55.75", resolved.get("latitude"));
        assertEquals("37.62", resolved.get("longitude"));
        assertEquals("temperature_2m", resolved.get("current"));
    }

    @Test
    void readsAssignedParamFromDocumentationSentence() {
        ParameterResolver resolver = resolver(url -> {
            throw new AssertionError("geocoding should not run");
        });
        ObjectNode operation = mapper.createObjectNode();
        ObjectNode parameter = operation.putArray("parameters").addObject();
        parameter.put("name", "network_id");
        parameter.put("required", true);
        parameter.put("in", "path");

        Map<String, String> resolved = resolver.resolve(
                model(),
                operation,
                "network_id обязателен. Для Любляны network_id = bicikelj.",
                "Станции Bicikelj",
                Map.of());

        assertEquals("bicikelj", resolved.get("network_id"));
    }

    @Test
    void leavesRequiredCoordinatesEmptyWhenContextHasNoPlace() {
        ParameterResolver resolver = resolver(url -> {
            throw new AssertionError("geocoding should not run without a place");
        });

        Map<String, String> resolved = resolver.resolve(
                model(),
                operation(),
                "Current weather forecast every 30 seconds",
                "Open-Meteo",
                Map.of());

        assertNull(resolved.get("latitude"));
        assertNull(resolved.get("longitude"));
        assertFalse(resolved.containsKey("latitude"));
    }

    private ParameterResolver resolver(com.diploma.platform.research.fetch.UrlFetcher fetcher) {
        return new ParameterResolver(fetcher, new DisabledLlmClient(), mapper);
    }

    private ObjectNode model() {
        ObjectNode model = mapper.createObjectNode();
        model.putArray("authSchemes");
        return model;
    }

    private ObjectNode operation() {
        ObjectNode operation = mapper.createObjectNode();
        var parameters = operation.putArray("parameters");
        ObjectNode latitude = parameters.addObject();
        latitude.put("name", "latitude");
        latitude.put("required", true);
        ObjectNode longitude = parameters.addObject();
        longitude.put("name", "longitude");
        longitude.put("required", true);
        ObjectNode current = parameters.addObject();
        current.put("name", "current");
        current.put("required", false);
        current.putObject("schema").putObject("items").putArray("enum").add("temperature_2m");
        return operation;
    }
}
