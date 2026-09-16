package com.diploma.platform.analytics.api;

import java.util.List;

import com.diploma.platform.analytics.ch.TelemetryEventRepository;
import com.diploma.platform.analytics.ch.TelemetryEventRow;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class MetricsController {

    private final TelemetryEventRepository repository;
    private final ObjectMapper objectMapper;

    public MetricsController(TelemetryEventRepository repository, ObjectMapper objectMapper) {
        this.repository = repository;
        this.objectMapper = objectMapper;
    }

    @GetMapping("/api/metrics")
    public List<MetricResponse> metrics(
            @RequestParam(required = false) String executionId,
            @RequestParam(required = false) String stage) {
        return repository.find(executionId, stage).stream()
                .map(this::toResponse)
                .toList();
    }

    private MetricResponse toResponse(TelemetryEventRow row) {
        try {
            return new MetricResponse(
                    row.eventId(),
                    row.type(),
                    row.connectorId(),
                    row.executionId(),
                    row.stage(),
                    row.ts(),
                    objectMapper.readTree(row.payload()));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Stored telemetry payload is not valid JSON", e);
        }
    }
}
