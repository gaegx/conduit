package com.diploma.platform.sandboxruntime.docker;

import java.time.Duration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;

public record SandboxSpec(
        String connectorId,
        String executionId,
        String versionId,
        String mode,
        JsonNode manifest,
        JsonNode params,
        Duration ttl,
        String contentDigest,
        String artifactUri,
        JsonNode secrets) {

    public SandboxSpec(
            String connectorId,
            String executionId,
            String versionId,
            String mode,
            JsonNode manifest,
            JsonNode params,
            Duration ttl,
            String contentDigest,
            String artifactUri) {
        this(connectorId, executionId, versionId, mode, manifest, params, ttl, contentDigest, artifactUri, null);
    }

    public SandboxSpec {
        if (secrets == null || secrets.isNull() || secrets.isMissingNode() || !secrets.isObject()) {
            secrets = JsonNodeFactory.instance.objectNode();
        }
    }
}
