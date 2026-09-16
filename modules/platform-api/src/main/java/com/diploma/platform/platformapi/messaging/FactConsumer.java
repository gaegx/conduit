package com.diploma.platform.platformapi.messaging;

import java.util.List;
import java.util.Map;

import com.diploma.platform.events.EventEnvelope;
import com.diploma.platform.events.EventEnvelopeJson;
import com.diploma.platform.platformapi.pipeline.PipelineService;

import jakarta.annotation.PostConstruct;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.connection.stream.Consumer;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.StreamReadOptions;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "platform-api.redis.fact-consumer.enabled", havingValue = "true", matchIfMissing = true)
class FactConsumer {

    static final String GROUP = "platform-api";

    private final StringRedisTemplate redisTemplate;
    private final PipelineService pipelineService;
    private final String consumerName;
    private volatile boolean groupReady;

    FactConsumer(
            StringRedisTemplate redisTemplate,
            PipelineService pipelineService,
            @Value("${platform-api.redis.consumer-name:${spring.application.name:platform-api}}") String consumerName) {
        this.redisTemplate = redisTemplate;
        this.pipelineService = pipelineService;
        this.consumerName = consumerName;
    }

    @PostConstruct
    void ensureConsumerGroup() {
        groupReady = tryEnsureConsumerGroup();
    }

    @Scheduled(fixedDelayString = "${platform-api.redis.poll-delay-ms:1000}")
    void poll() {
        if (!groupReady) {
            groupReady = tryEnsureConsumerGroup();
        }
        if (!groupReady) {
            return;
        }

        List<MapRecord<String, Object, Object>> records;
        try {
            records = redisTemplate.opsForStream().read(
                    Consumer.from(GROUP, consumerName),
                    StreamReadOptions.empty().count(10),
                    StreamOffset.create(StreamNames.PLATFORM_FACTS, ReadOffset.lastConsumed()));
        } catch (RedisConnectionFailureException e) {
            groupReady = false;
            return;
        } catch (DataAccessException e) {
            if (String.valueOf(e.getMessage()).contains("NOGROUP")) {
                groupReady = false;
                return;
            }
            throw e;
        }

        if (records == null || records.isEmpty()) {
            return;
        }

        for (MapRecord<String, Object, Object> record : records) {
            handle(record);
        }
    }

    private boolean tryEnsureConsumerGroup() {
        try {
            redisTemplate.opsForStream().createGroup(StreamNames.PLATFORM_FACTS, ReadOffset.from("0-0"), GROUP);
            return true;
        } catch (RedisConnectionFailureException e) {
            return false;
        } catch (DataAccessException e) {
            if (isBusyGroup(e)) {
                return true;
            }
            String message = String.valueOf(e.getMessage());
            if (!message.contains("no such key")) {
                throw e;
            }
            redisTemplate.opsForStream().add(StreamNames.PLATFORM_FACTS, Map.of("bootstrap", "true"));
            redisTemplate.opsForStream().createGroup(StreamNames.PLATFORM_FACTS, ReadOffset.from("0-0"), GROUP);
            return true;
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

    private void handle(MapRecord<String, Object, Object> record) {
        Map<Object, Object> body = record.getValue();
        Object payload = body.get("payload");
        if (payload instanceof String json) {
            EventEnvelope envelope = EventEnvelopeJson.fromJson(json);
            pipelineService.applyFact(envelope);
        }
        redisTemplate.opsForStream().acknowledge(StreamNames.PLATFORM_FACTS, GROUP, record.getId());
    }
}
