package com.diploma.platform.sandboxruntime.messaging;

import java.util.Map;
import java.util.Objects;

import com.diploma.platform.events.EventEnvelope;
import com.diploma.platform.events.EventEnvelopeJson;

import org.springframework.data.redis.core.StringRedisTemplate;

public final class RedisStreamFactPublisher implements FactPublisher {

    private final StringRedisTemplate redisTemplate;

    public RedisStreamFactPublisher(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    @Override
    public void publish(EventEnvelope envelope) {
        Objects.requireNonNull(envelope, "envelope must not be null");
        redisTemplate.opsForStream().add(StreamNames.PLATFORM_FACTS, Map.of(
                "type", envelope.type().wireValue(),
                "payload", EventEnvelopeJson.toJson(envelope)));
    }
}
