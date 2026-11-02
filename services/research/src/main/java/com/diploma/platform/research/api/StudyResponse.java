package com.diploma.platform.research.api;

import java.util.List;

import com.diploma.platform.research.github.ConnectorPublisher;
import com.fasterxml.jackson.databind.JsonNode;

public record StudyResponse(
        JsonNode apiModel,
        String manifestYaml,
        List<String> warnings,
        double confidence,
        List<String> selectedOperationIds,
        ConnectorPublisher.PublishResult publish
) {
}
