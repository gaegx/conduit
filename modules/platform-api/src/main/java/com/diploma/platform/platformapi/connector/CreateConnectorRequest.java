package com.diploma.platform.platformapi.connector;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Create connector from either a parsed manifest object or YAML text.
 * Prefer {@code manifestYaml} for Manifest v1; {@code manifest} kept for legacy JSON samples.
 */
record CreateConnectorRequest(String name, JsonNode manifest, String manifestYaml) {
}
