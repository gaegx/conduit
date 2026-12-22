package com.diploma.platform.research.gap;

import java.util.List;
import java.util.Map;

import com.diploma.platform.research.GapCode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

class GapDetectorTest {

    private final GapDetector detector = new GapDetector();
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void detectsMissingBaseUrlAndPollingInterval() {
        ObjectNode model = mapper.createObjectNode();
        model.putObject("api").put("title", "X").put("baseUrl", "");
        model.putArray("authSchemes");
        var ops = model.putArray("operations");
        var op = ops.addObject();
        op.put("id", "getPrice");
        op.put("method", "GET");
        op.put("path", "/ticker");
        op.put("connectorCandidate", "polling");
        model.putArray("warnings");
        model.put("confidence", 0.9);

        List<DetectedGap> gaps = detector.detect(
                model,
                "bitcoin price",
                "http",
                null,
                null,
                Map.of(),
                Map.of(),
                List.of(op),
                false,
                List.of());

        assertTrue(gaps.stream().anyMatch(g -> g.code() == GapCode.BASE_URL_MISSING));
        assertTrue(gaps.stream().anyMatch(g -> g.code() == GapCode.POLLING_INTERVAL));
    }

    @Test
    void detectsTransportAmbiguity() {
        ObjectNode model = mapper.createObjectNode();
        model.putObject("api").put("title", "X").put("baseUrl", "https://api.example.com");
        model.putArray("authSchemes");
        var ops = model.putArray("operations");
        var http = ops.addObject();
        http.put("id", "getPrice");
        http.put("method", "GET");
        http.put("path", "/ticker");
        http.put("connectorCandidate", "polling");
        var ws = ops.addObject();
        ws.put("id", "streamPrice");
        ws.put("transport", "websocket");
        ws.put("method", "WS");
        ws.put("url", "wss://api.example.com/stream");
        ws.put("connectorCandidate", "websocket");
        model.putArray("warnings");
        model.put("confidence", 0.9);

        List<DetectedGap> gaps = detector.detect(
                model,
                "price every 60 seconds",
                null,
                "60s",
                null,
                Map.of(),
                Map.of(),
                List.of(http),
                false,
                List.of());

        assertTrue(gaps.stream().anyMatch(g -> g.code() == GapCode.TRANSPORT_AMBIGUOUS));
    }

    @Test
    void acceptsTransportAnswerWhenDocsHaveNoConnectorCandidate() {
        ObjectNode model = mapper.createObjectNode();
        model.putObject("api").put("title", "Binance").put("baseUrl", "https://api.binance.com");
        model.putArray("authSchemes");
        var op = model.putArray("operations").addObject();
        op.put("id", "getCurrentAveragePrice");
        op.put("method", "GET");
        op.put("path", "/api/v3/avgPrice");
        model.putArray("warnings");
        model.put("confidence", 0.9);

        List<DetectedGap> unanswered = detector.detect(
                model,
                "average price every 5 seconds",
                null,
                "5s",
                "getCurrentAveragePrice",
                Map.of(),
                Map.of("symbol", "BTCUSDT"),
                List.of(op),
                false,
                List.of());
        assertTrue(unanswered.stream().anyMatch(g -> g.code() == GapCode.NO_CONNECTOR_CANDIDATE));

        List<DetectedGap> answered = detector.detect(
                model,
                "average price every 5 seconds",
                "http",
                "5s",
                "getCurrentAveragePrice",
                Map.of(),
                Map.of("symbol", "BTCUSDT"),
                List.of(op),
                false,
                List.of());
        assertTrue(answered.stream().noneMatch(g -> g.code() == GapCode.NO_CONNECTOR_CANDIDATE));
    }

    @Test
    void russianDocsIntervalDoesNotAskAgain() {
        ObjectNode model = mapper.createObjectNode();
        model.putObject("api").put("title", "CityBikes").put("baseUrl", "https://api.citybik.es");
        model.putArray("authSchemes");
        var op = model.putArray("operations").addObject();
        op.put("id", "stations");
        op.put("method", "GET");
        op.put("path", "/v2/networks/bicikelj");
        op.put("connectorCandidate", "polling");
        model.putArray("warnings");
        model.put("confidence", 0.9);

        List<DetectedGap> gaps = detector.detect(
                model,
                "Собирать станции каждые 30 секунд.",
                "http",
                null,
                null,
                Map.of(),
                Map.of(),
                List.of(op),
                false,
                List.of());

        assertTrue(gaps.stream().noneMatch(g -> g.code() == GapCode.POLLING_INTERVAL));
    }

    @Test
    void asksForMissingRequiredQueryParams() {
        ObjectNode model = mapper.createObjectNode();
        model.putObject("api").put("title", "Open-Meteo").put("baseUrl", "https://api.open-meteo.com");
        model.putArray("authSchemes");
        var op = model.putArray("operations").addObject();
        op.put("id", "getForecast");
        op.put("method", "GET");
        op.put("path", "/v1/forecast");
        op.put("connectorCandidate", "polling");
        var latitude = op.putArray("parameters").addObject();
        latitude.put("name", "latitude");
        latitude.put("in", "query");
        latitude.put("required", true);
        model.putArray("warnings");
        model.put("confidence", 0.9);

        List<DetectedGap> gaps = detector.detect(
                model,
                "current weather every 30 seconds",
                "http",
                "30s",
                null,
                Map.of(),
                Map.of(),
                List.of(op),
                false,
                List.of());

        assertTrue(gaps.stream().anyMatch(g -> g.code() == GapCode.REQUIRED_PARAM && "latitude".equals(g.detail())));
    }
}
