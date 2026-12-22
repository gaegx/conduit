package com.diploma.platform.analytics.records;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

class CollectedCsvTest {

    @Test
    void writesHeaderAndEscapesPayload() {
        String csv = CollectedCsv.render(List.of(new CollectedRecord(
                Instant.parse("2026-12-20T12:00:00Z"),
                "connector-1",
                "execution-1",
                "RUNNING",
                "BINANCE_TICKER",
                "market.binance",
                "{\"price\":\"1,2\"}")));

        assertThat(csv).startsWith("ts,connector_id,execution_id,stage,event_type,topic,payload\n");
        assertThat(csv).contains("\"{\"\"price\"\":\"\"1,2\"\"}\"");
    }
}
