package com.diploma.platform.research.pipeline;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.junit.jupiter.api.Test;

class OperationSelectorLanguageTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void russianIntentDoesNotMatchEnglishDocsAndFallsBackToFirstOperation() {
        assertEquals("getCoverage", selected("последний курс евро и доллара"));
    }

    @Test
    void englishIntentSelectsExchangeRates() {
        assertEquals("getRates", selected("latest euro dollar exchange rate"));
    }

    private String selected(String intent) {
        ObjectNode model = mapper.createObjectNode();
        ArrayNode operations = model.putArray("operations");
        operations.add(operation(
                "getCoverage",
                "/coverage",
                "Get queryable history coverage",
                "Returns the first and last eligible observation dates"));
        operations.add(operation(
                "getRates",
                "/rates",
                "Get exchange rates",
                "Returns exchange rates. Without date params, returns the latest rates."));
        return new OperationSelector().select(model, intent).getFirst().path("id").asText();
    }

    private ObjectNode operation(String id, String path, String summary, String description) {
        ObjectNode op = mapper.createObjectNode();
        op.put("id", id);
        op.put("method", "GET");
        op.put("path", path);
        op.put("summary", summary);
        op.put("description", description);
        op.put("connectorCandidate", "polling");
        return op;
    }
}
