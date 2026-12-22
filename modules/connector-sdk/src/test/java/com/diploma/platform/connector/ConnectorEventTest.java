package com.diploma.platform.connector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

class ConnectorEventTest {

    @Test
    void copiesPayloadAndMetadata() {
        ConnectorEvent event = new ConnectorEvent(
                "WEATHER_SNAPSHOT",
                Instant.parse("2026-09-17T12:00:00Z"),
                "connectors.weather.current",
                Map.of("temp", 15.2),
                null,
                Map.of("connectorId", "c1"));

        assertThat(event.eventType()).isEqualTo("WEATHER_SNAPSHOT");
        assertThat(event.payload()).containsEntry("temp", 15.2);
        assertThat(event.metadata()).containsEntry("connectorId", "c1");
    }

    @Test
    void dropsNullPayloadValues() {
        Map<String, Object> payload = new HashMap<>();
        payload.put("temperature_2m", 1.2);
        payload.put("rain", null);

        ConnectorEvent event = new ConnectorEvent(
                "OPEN_METEO",
                Instant.parse("2026-09-17T12:00:00Z"),
                "connectors.open.meteo",
                payload,
                null,
                Map.of());

        assertThat(event.payload()).containsEntry("temperature_2m", 1.2);
        assertThat(event.payload()).doesNotContainKey("rain");
    }

    @Test
    void rejectsNullEventType() {
        assertThatThrownBy(() -> new ConnectorEvent(
                null,
                Instant.now(),
                "topic",
                Map.of(),
                null,
                Map.of()))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("eventType");
    }
}
