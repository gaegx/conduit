package com.diploma.platform.sandboxruntime.docker;

import java.time.Duration;

import com.fasterxml.jackson.databind.JsonNode;

public record SandboxSpec(
        String connectorId,
        String executionId,
        String versionId,
        String mode,
        JsonNode manifest,
        JsonNode params,
        Duration ttl,
        String contentDigest,
        String artifactUri) {
}
