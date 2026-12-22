package com.diploma.platform.analytics.records;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;

import com.diploma.platform.analytics.ch.TelemetryEventRepository;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class CollectedCsvExporter {

    private static final Logger log = LoggerFactory.getLogger(CollectedCsvExporter.class);
    private static final DateTimeFormatter MINUTE = DateTimeFormatter.ofPattern("yyyyMMddHHmm").withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter HOUR = DateTimeFormatter.ofPattern("yyyyMMddHH").withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyyMMdd").withZone(ZoneOffset.UTC);

    private final TelemetryEventRepository repository;
    private final CollectedCsvStore store;

    public CollectedCsvExporter(TelemetryEventRepository repository, CollectedCsvStore store) {
        this.repository = repository;
        this.store = store;
    }

    @Scheduled(fixedDelayString = "${analytics.csv.export-delay-ms:60000}")
    public void exportRecent() {
        Instant now = Instant.now();
        for (String connectorId : repository.connectorIdsWithEventsSince(now.minus(2, ChronoUnit.DAYS))) {
            exportWindow(connectorId, "minute", now.truncatedTo(ChronoUnit.MINUTES), MINUTE);
            exportWindow(connectorId, "hour", now.truncatedTo(ChronoUnit.HOURS), HOUR);
            exportWindow(connectorId, "day", now.truncatedTo(ChronoUnit.DAYS), DAY);
        }
    }

    public String archiveUri(String connectorId, RecordWindow window, Instant now) {
        return switch (window) {
            case MINUTE -> store.uri(key(connectorId, "minute", MINUTE.format(now.truncatedTo(ChronoUnit.MINUTES))));
            case HOUR -> store.uri(key(connectorId, "hour", HOUR.format(now.truncatedTo(ChronoUnit.HOURS))));
            case DAY -> store.uri(key(connectorId, "day", DAY.format(now.truncatedTo(ChronoUnit.DAYS))));
        };
    }

    private void exportWindow(String connectorId, String window, Instant start, DateTimeFormatter stamp) {
        try {
            var records = repository.findCollected(connectorId, start);
            if (records.isEmpty()) {
                return;
            }
            store.put(key(connectorId, window, stamp.format(start)), CollectedCsv.render(records).getBytes(StandardCharsets.UTF_8));
        } catch (RuntimeException ex) {
            log.warn("Collected CSV export failed for {} {}: {}", connectorId, window, ex.toString());
        }
    }

    static String key(String connectorId, String window, String stamp) {
        return "collected/" + connectorId + "/" + window + "/" + stamp + ".csv";
    }
}
