package com.diploma.platform.events;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class EventEnvelopeSerdeTest {

    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
    }

    @Test
    void roundTripsEnvelope() throws Exception {
        var env = new EventEnvelope(
                UUID.randomUUID().toString(),
                EventType.SANDBOX_START,
                "conn-1", "exec-1", "ver-1",
                PipelineStageName.SANDBOX,
                Instant.parse("2026-09-14T12:00:00Z"),
                objectMapper.readTree("{\"mode\":\"SANDBOX\"}")
        );
        String json = EventEnvelopeJson.toJson(env);
        EventEnvelope back = EventEnvelopeJson.fromJson(json);
        assertThat(back.type()).isEqualTo(EventType.SANDBOX_START);
        assertThat(back.payload().get("mode").asText()).isEqualTo("SANDBOX");
    }
}
