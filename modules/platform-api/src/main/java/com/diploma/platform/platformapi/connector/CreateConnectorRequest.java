package com.diploma.platform.platformapi.connector;

import com.fasterxml.jackson.databind.JsonNode;

record CreateConnectorRequest(String name, JsonNode manifest) {
}
