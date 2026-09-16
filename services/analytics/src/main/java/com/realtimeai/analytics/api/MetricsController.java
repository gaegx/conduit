package com.realtimeai.analytics.api;

import com.realtimeai.analytics.ingest.TelemetryIngestConsumer;
import com.realtimeai.common.messaging.EventEnvelope;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api")
public class MetricsController {

    private final TelemetryIngestConsumer ingest;

    public MetricsController(TelemetryIngestConsumer ingest) {
        this.ingest = ingest;
    }

    @GetMapping("/events")
    public List<EventEnvelope> events(@RequestParam(required = false) String executionId) {
        if (executionId == null || executionId.isBlank()) {
            return ingest.recent();
        }
        return ingest.recent().stream()
                .filter(e -> executionId.equals(e.executionId()))
                .toList();
    }

    @GetMapping("/metrics/health-stub")
    public String healthStub() {
        return "ok — ClickHouse writer not wired yet; events buffered in memory";
    }
}
