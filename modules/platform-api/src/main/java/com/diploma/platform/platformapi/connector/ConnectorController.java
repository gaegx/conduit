package com.diploma.platform.platformapi.connector;

import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.databind.JsonNode;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/connectors")
class ConnectorController {

    private final ConnectorService service;

    ConnectorController(ConnectorService service) {
        this.service = service;
    }

    @PostMapping
    ConnectorResponse create(@RequestBody CreateConnectorRequest request) {
        return service.create(request);
    }

    @GetMapping
    List<ConnectorResponse> findAll() {
        return service.findAll();
    }

    @GetMapping("/{id}")
    ConnectorResponse findById(@PathVariable UUID id) {
        return service.findById(id);
    }
}

record ConnectorResponse(UUID id, String name, int versionNumber, String status, JsonNode manifest) {
}
