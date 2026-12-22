package com.diploma.platform.sandboxruntime.messaging;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import com.diploma.platform.events.EventEnvelope;
import com.diploma.platform.events.EventEnvelopeJson;

import jakarta.annotation.PostConstruct;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.connection.stream.Consumer;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.connection.stream.StreamReadOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
class RedisCommandStreamConsumer {

    static final String GROUP = "sandbox-runtime";

    private static final Logger log = LoggerFactory.getLogger(RedisCommandStreamConsumer.class);

    private final StringRedisTemplate redisTemplate;
    private final CommandConsumer commandConsumer;
    private final String consumerName;
    private final Duration reclaimMinIdle;

    RedisCommandStreamConsumer(
            StringRedisTemplate redisTemplate, CommandConsumer commandConsumer, String consumerName) {
        this(redisTemplate, commandConsumer, consumerName, RedisStreamPendingReclaim.DEFAULT_MIN_IDLE.toMillis());
    }

    @Autowired
    RedisCommandStreamConsumer(
            StringRedisTemplate redisTemplate,
            CommandConsumer commandConsumer,
            @Value("${sandbox-runtime.redis.consumer-name:${spring.application.name:sandbox-runtime}}") String consumerName,
            @Value("${sandbox-runtime.redis.reclaim-idle-ms:30000}") long reclaimIdleMs) {
        this.redisTemplate = redisTemplate;
        this.commandConsumer = commandConsumer;
        this.consumerName = consumerName;
        this.reclaimMinIdle = Duration.ofMillis(Math.max(1L, reclaimIdleMs));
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
        List<MapRecord<String, Object, Object>> reclaimed = RedisStreamPendingReclaim.claimIdle(
                redisTemplate, StreamNames.PLATFORM_COMMANDS, GROUP, consumerName, reclaimMinIdle);
        handleAll(reclaimed);

        List<MapRecord<String, Object, Object>> records = redisTemplate.opsForStream().read(
                Consumer.from(GROUP, consumerName),
                StreamReadOptions.empty().count(10).block(Duration.ofMillis(100)),
                StreamOffset.create(StreamNames.PLATFORM_COMMANDS, ReadOffset.lastConsumed()));

        handleAll(records);
    }

    private void handleAll(List<MapRecord<String, Object, Object>> records) {
        if (records == null || records.isEmpty()) {
            return;
        }
        for (MapRecord<String, Object, Object> record : records) {
            handle(record);
        }
    }

    private void handle(MapRecord<String, Object, Object> record) {
        try {
            process(record);
            redisTemplate.opsForStream().acknowledge(StreamNames.PLATFORM_COMMANDS, GROUP, record.getId());
        } catch (RuntimeException e) {
            log.error("Command handler failed for record {}; leaving pending", record.getId(), e);
        }
    }

    private void process(MapRecord<String, Object, Object> record) {
        Map<Object, Object> body = record.getValue();
        Object payload = body == null ? null : body.get("payload");
        if (!(payload instanceof String json) || json.isBlank()) {
            log.warn("Poison command record {} missing payload; acknowledging", record.getId());
            return;
        }
        EventEnvelope envelope;
        try {
            envelope = EventEnvelopeJson.fromJson(json);
        } catch (RuntimeException e) {
            log.warn("Poison command record {} unparseable; acknowledging", record.getId(), e);
            return;
        }
        commandConsumer.onMessage(envelope);
    }
}
