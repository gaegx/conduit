package com.diploma.platform.research;

import java.util.List;

import com.diploma.platform.research.github.ConnectorPublisher;
import com.fasterxml.jackson.databind.JsonNode;

public record ResearchResult(
        ResearchStatus status,
        JsonNode apiModel,
        String manifestYaml,
        List<String> warnings,
        double confidence,
        List<String> selectedOperationIds,
        List<ResearchQuestion> questions,
        String errorCode,
        String errorMessage,
        ConnectorPublisher.PublishResult publish
) {
    public static ResearchResult success(
            JsonNode apiModel,
            String manifestYaml,
            List<String> warnings,
            double confidence,
            List<String> selectedOperationIds,
            ConnectorPublisher.PublishResult publish) {
        return new ResearchResult(
                ResearchStatus.SUCCESS,
                apiModel,
                manifestYaml,
                List.copyOf(warnings),
                confidence,
                List.copyOf(selectedOperationIds),
                List.of(),
                null,
                null,
                publish);
    }

    public static ResearchResult needsInput(
            JsonNode apiModel,
            List<String> warnings,
            double confidence,
            List<String> selectedOperationIds,
            List<ResearchQuestion> questions) {
        return new ResearchResult(
                ResearchStatus.NEEDS_INPUT,
                apiModel,
                null,
                List.copyOf(warnings),
                confidence,
                selectedOperationIds == null ? List.of() : List.copyOf(selectedOperationIds),
                List.copyOf(questions),
                null,
                null,
                null);
    }

    public static ResearchResult failed(String code, String message, List<String> warnings) {
        return new ResearchResult(
                ResearchStatus.FAILED,
                null,
                null,
                warnings == null ? List.of() : List.copyOf(warnings),
                0.0,
                List.of(),
                List.of(),
                code,
                message,
                null);
    }
}
