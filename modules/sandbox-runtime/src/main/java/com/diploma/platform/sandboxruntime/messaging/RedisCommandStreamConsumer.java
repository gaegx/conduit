package com.diploma.platform.sandboxruntime.messaging;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import com.diploma.platform.events.EventEnvelope;
import com.diploma.platform.events.EventEnvelopeJson;

import jakarta.annotation.PostConstruct;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.connection.stream.Consumer;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.stream.StreamMessageListenerContainer.StreamReadRequest;
import org.springframework.data.redis.connection.stream.StreamReadOptions;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
class RedisCommandStreamConsumer {

    static final String GROUP = "sandbox-runtime";

    private final StringRedisTemplate redisTemplate;
    private final CommandConsumer commandConsumer;
    private final String consumerName;

    RedisCommandStreamConsumer(
            StringRedisTemplate redisTemplate,
            CommandConsumer commandConsumer,
            @Value("${sandbox-runtime.redis.consumer-name:${spring.application.name:sandbox-runtime}}") String consumerName) {
        this.redisTemplate = redisTemplate;
        this.commandConsumer = commandConsumer;
        this.consumerName = consumerName;
    }

    @PostConstruct
    void ensureConsumerGroup() {
        try {
            redisTemplate.opsForStream().createGroup(StreamNames.PLATFORM_COMMANDS, ReadOffset.from("0-0"), GROUP);
        } catch (DataAccessException e) {
            if (!isBusyGroup(e)) {
                throw e;
            }
        }
    }

    private static boolean isBusyGroup(Throwable error) {
        for (Throwable current = error; current != null; current = current.getCause()) {
            if (String.valueOf(current.getMessage()).contains("BUSYGROUP")) {
                return true;
            }
        }
        return false;
    }

    @Scheduled(fixedDelayString = "${sandbox-runtime.redis.poll-delay-ms:1000}")
    void poll() {
        List<MapRecord<String, Object, Object>> records = redisTemplate.opsForStream().read(
                Consumer.from(GROUP, consumerName),
                StreamReadOptions.empty().count(10).block(Duration.ofMillis(100)),
                StreamOffset.create(StreamNames.PLATFORM_COMMANDS, ReadOffset.lastConsumed()));

        if (records == null || records.isEmpty()) {
            return;
        }

        for (MapRecord<String, Object, Object> record : records) {
            handle(record);
        }
    }

    private void handle(MapRecord<String, Object, Object> record) {
        Map<Object, Object> body = record.getValue();
        EventEnvelope envelope = EventEnvelopeJson.fromJson((String) body.get("payload"));
        commandConsumer.onMessage(envelope);
        redisTemplate.opsForStream().acknowledge(StreamNames.PLATFORM_COMMANDS, GROUP, record.getId());
    }
}
