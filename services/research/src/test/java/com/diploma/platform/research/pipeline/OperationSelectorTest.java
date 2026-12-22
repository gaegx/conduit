package com.diploma.platform.research.pipeline;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.junit.jupiter.api.Test;

class OperationSelectorTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void docsTextChoosesTheStationEndpointWhenGoalIsOmitted() {
        ObjectNode model = mapper.createObjectNode();
        var operations = model.putArray("operations");
        ObjectNode networks = operations.addObject();
        networks.put("id", "listNetworks");
        networks.put("summary", "List bike share networks");
        networks.put("path", "/v2/networks");
        networks.put("connectorCandidate", "polling");
        ObjectNode stations = operations.addObject();
        stations.put("id", "networkStations");
        stations.put("summary", "Stations of one network");
        stations.put("description", "Collect every station free bikes and empty slots");
        stations.put("path", "/v2/networks/{network_id}");
        stations.put("connectorCandidate", "polling");

        String docs = """
                Для сбора станций метод списка сетей использовать не нужно.
                Нужен метод станций одной сети: GET /v2/networks/{network_id}.
                Collect every station free bikes and empty slots.
                """;

        var selected = new OperationSelector().select(model, docs);

        assertThat(selected).hasSize(1);
        assertThat(selected.getFirst().path("id").asText()).isEqualTo("networkStations");
    }
}
