package com.diploma.platform.research.pipeline;

import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;

public record OperationSelection(
        List<JsonNode> selected,
        boolean ambiguous,
        List<String> candidateIds
) {
}
