package com.diploma.platform.platformapi.messaging;

import java.util.Map;
import java.util.Objects;

import com.diploma.platform.events.EventEnvelope;
import com.diploma.platform.events.EventEnvelopeJson;

import org.springframework.data.redis.core.StringRedisTemplate;

final class RedisStreamCommandPublisher implements CommandPublisher {

    private final StringRedisTemplate redisTemplate;

    RedisStreamCommandPublisher(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    @Override
    public void publish(EventEnvelope envelope) {
        Objects.requireNonNull(envelope, "envelope must not be null");
        redisTemplate.opsForStream().add(StreamNames.PLATFORM_COMMANDS, Map.of(
                "type", envelope.type().wireValue(),
                "payload", EventEnvelopeJson.toJson(envelope)));
    }
}
