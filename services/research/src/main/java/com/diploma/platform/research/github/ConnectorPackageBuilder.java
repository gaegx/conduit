package com.diploma.platform.research.github;

import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Builds files that represent a studied connector for GitHub publish.
 * Extension point for future {@link ConnectorPackageKind#JAVA_SDK}.
 */
public interface ConnectorPackageBuilder {

    ConnectorPackageKind kind();

    List<RepoFile> build(String connectorId, JsonNode apiModel, String manifestYaml);
}
