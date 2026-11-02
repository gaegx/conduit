package com.diploma.platform.connector;

import java.util.Map;
import java.util.Optional;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Runtime-provided context for a connector instance.
 */
public interface ConnectorContext {

    String connectorId();

    String executionId();

    String versionId();

    ConnectorMode mode();

    /**
     * Resolved connector manifest tree (YAML already parsed).
     */
    JsonNode config();

    Map<String, String> params();

    SecretsProvider secrets();

    EventEmitter events();

    MetricEmitter metrics();

    default Optional<String> param(String name) {
        return Optional.ofNullable(params().get(name));
    }
}
