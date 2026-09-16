package com.realtimeai.runtime.messaging;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.realtimeai.common.messaging.EventEnvelope;
import com.realtimeai.common.messaging.StreamNames;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.connection.stream.StreamRecords;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.util.Map;

@Component
public class FactPublisher {

    private static final Logger log = LoggerFactory.getLogger(FactPublisher.class);

    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;

    public FactPublisher(StringRedisTemplate redis, ObjectMapper objectMapper) {
        this.redis = redis;
        this.objectMapper = objectMapper;
    }

    public void publishFact(EventEnvelope envelope) {
        publish(StreamNames.FACTS, envelope);
    }

    public void publishTelemetry(EventEnvelope envelope) {
        publish(StreamNames.TELEMETRY, envelope);
    }

    private void publish(String stream, EventEnvelope envelope) {
        try {
            String json = objectMapper.writeValueAsString(envelope);
            redis.opsForStream().add(
                    StreamRecords.string(Map.of("payload", json)).withStreamKey(stream)
            );
            log.info("Published {} type={} executionId={}", stream, envelope.type(), envelope.executionId());
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize event", e);
        }
    }
}
