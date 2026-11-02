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
                List.of(http),
                false,
                List.of());

        assertTrue(gaps.stream().anyMatch(g -> g.code() == GapCode.TRANSPORT_AMBIGUOUS));
    }
}
