package com.diploma.platform.analytics.records;

import java.time.Instant;
import java.util.List;

import com.diploma.platform.analytics.ch.TelemetryEventRepository;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class RecordsController {

    private final TelemetryEventRepository repository;

    public RecordsController(TelemetryEventRepository repository) {
        this.repository = repository;
    }

    @GetMapping("/api/records")
    public List<CollectedRecord> records(
            @RequestParam String connectorId,
            @RequestParam String window) {
        return load(connectorId, window);
    }

    @GetMapping(value = "/api/records.csv", produces = "text/csv")
    public String recordsCsv(
            @RequestParam String connectorId,
            @RequestParam String window) {
        return CollectedCsv.render(load(connectorId, window));
    }

    private List<CollectedRecord> load(String connectorId, String window) {
        if (connectorId == null || connectorId.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "connectorId is required");
        }
        RecordWindow parsed;
        try {
            parsed = RecordWindow.parse(window);
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage());
        }
        return repository.findCollected(connectorId, parsed.start(Instant.now()));
    }
}
