package com.realtimeai.platform.messaging;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.realtimeai.common.messaging.EventEnvelope;
import com.realtimeai.common.messaging.StreamNames;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.connection.stream.StreamRecords;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

@Component
public class CommandPublisher {

    private static final Logger log = LoggerFactory.getLogger(CommandPublisher.class);

    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;

    public CommandPublisher(StringRedisTemplate redis, ObjectMapper objectMapper) {
        this.redis = redis;
        this.objectMapper = objectMapper;
    }

    public void publish(EventEnvelope envelope) {
        try {
            String json = objectMapper.writeValueAsString(envelope);
            redis.opsForStream().add(
                    StreamRecords.string(java.util.Map.of("payload", json)).withStreamKey(StreamNames.COMMANDS)
            );
            log.info("Published command type={} executionId={}", envelope.type(), envelope.executionId());
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize command", e);
        }
    }
}
