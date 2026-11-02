package com.diploma.platform.research.api;

import java.util.List;

import com.diploma.platform.research.ResearchQuestion;
import com.diploma.platform.research.ResearchResult;
import com.diploma.platform.research.ResearchStatus;
import com.fasterxml.jackson.databind.JsonNode;

public record NeedsInputResponse(
        ResearchStatus status,
        JsonNode apiModel,
        List<String> warnings,
        double confidence,
        List<String> selectedOperationIds,
        List<ResearchQuestion> questions
) {
    public static NeedsInputResponse from(ResearchResult result) {
        return new NeedsInputResponse(
                ResearchStatus.NEEDS_INPUT,
                result.apiModel(),
                result.warnings(),
                result.confidence(),
                result.selectedOperationIds(),
                result.questions());
    }
}
