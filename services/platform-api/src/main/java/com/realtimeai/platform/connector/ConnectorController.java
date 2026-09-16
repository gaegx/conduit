package com.realtimeai.platform.connector;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/connectors")
public class ConnectorController {

    private final ConnectorRepository repository;

    public ConnectorController(ConnectorRepository repository) {
        this.repository = repository;
    }

    @GetMapping
    public List<ConnectorResponse> list() {
        return repository.findAll().stream()
                .map(this::toResponse)
                .toList();
    }

    @GetMapping("/{id}")
    public ConnectorResponse get(@PathVariable UUID id) {
        return repository.findById(id)
                .map(this::toResponse)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ConnectorResponse create(@RequestBody CreateConnectorRequest request) {
        ConnectorEntity entity = new ConnectorEntity();
        entity.setName(request.name() == null || request.name().isBlank() ? "unnamed" : request.name());
        return toResponse(repository.save(entity));
    }

    private ConnectorResponse toResponse(ConnectorEntity entity) {
        return new ConnectorResponse(
                entity.getId().toString(),
                entity.getName(),
                entity.getStatus()
        );
    }
}
