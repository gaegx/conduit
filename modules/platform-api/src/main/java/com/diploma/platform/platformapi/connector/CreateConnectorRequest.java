package com.diploma.platform.platformapi.connector;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Create connector from Manifest YAML/object, or from Research input (docs → Manifest path).
 * Prefer {@code manifestYaml} for Manifest v1; {@code researchInput} starts the Research gate.
 */
record CreateConnectorRequest(String name, JsonNode manifest, String manifestYaml, JsonNode researchInput) {
}
