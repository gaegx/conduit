package com.diploma.platform.platformapi.connector;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.diploma.platform.platformapi.connector.ConnectorRepository.ConnectorRow;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class ConnectorService {

    private static final Set<String> SUPPORTED_TRANSPORTS = Set.of("http", "websocket", "webhook");

    private final ConnectorRepository repository;

    ConnectorService(ConnectorRepository repository) {
        this.repository = repository;
    }

    @Transactional
    ConnectorResponse create(CreateConnectorRequest request) {
        validate(request);
        return toResponse(repository.create(request.name().trim(), request.manifest()));
    }

    List<ConnectorResponse> findAll() {
        return repository.findAll().stream()
                .map(this::toResponse)
                .toList();
    }

    ConnectorResponse findById(UUID id) {
        return repository.findById(id)
                .map(this::toResponse)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Connector not found"));
    }

    private void validate(CreateConnectorRequest request) {
        if (request == null || request.name() == null || request.name().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Connector name is required");
        }
        if (request.manifest() == null || !request.manifest().isObject()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Manifest is required");
        }

        String transport = request.manifest().path("transport").asText(null);
        if (!SUPPORTED_TRANSPORTS.contains(transport)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported manifest transport");
        }
    }

    private ConnectorResponse toResponse(ConnectorRow row) {
        return new ConnectorResponse(row.id(), row.name(), row.versionNumber(), row.status(), row.manifest());
    }
}
