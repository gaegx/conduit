package com.diploma.platform.sandboxruntime.messaging;

import java.util.Map;
import java.util.Objects;
import java.util.Set;

import com.diploma.platform.events.EventEnvelope;
import com.diploma.platform.events.EventEnvelopeJson;
import com.diploma.platform.events.EventType;

import org.springframework.data.redis.core.StringRedisTemplate;

public final class RedisStreamFactPublisher implements FactPublisher {

    private static final Set<EventType> TELEMETRY_TYPES = Set.of(
            EventType.TELEMETRY_EVENT,
            EventType.TELEMETRY_METRIC);

    private final StringRedisTemplate redisTemplate;

    public RedisStreamFactPublisher(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    @Override
    public void publish(EventEnvelope envelope) {
        Objects.requireNonNull(envelope, "envelope must not be null");
        String stream = TELEMETRY_TYPES.contains(envelope.type())
                ? StreamNames.PLATFORM_TELEMETRY
                : StreamNames.PLATFORM_FACTS;
        Map<String, String> body = Map.of(
                "type", envelope.type().wireValue(),
                "payload", EventEnvelopeJson.toJson(envelope));
        redisTemplate.opsForStream().add(stream, body);
        // Mirror telemetry onto facts so platform-api can push SSE live logs.
        if (TELEMETRY_TYPES.contains(envelope.type())) {
            redisTemplate.opsForStream().add(StreamNames.PLATFORM_FACTS, body);
        }
    }
}
