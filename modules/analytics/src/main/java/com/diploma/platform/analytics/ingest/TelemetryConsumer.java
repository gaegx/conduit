package com.diploma.platform.analytics.ingest;

import java.util.List;
import java.util.Map;

import com.diploma.platform.analytics.ch.TelemetryEventRepository;
import com.diploma.platform.events.EventEnvelope;
import com.diploma.platform.events.EventEnvelopeJson;

import jakarta.annotation.PostConstruct;

import org.springframework.beans.factory.annotation.Value;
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
public class TelemetryConsumer {

    static final String GROUP = "analytics";

    private final StringRedisTemplate redisTemplate;
    private final TelemetryEventRepository repository;
    private final String consumerName;
    private volatile boolean factsGroupReady;
    private volatile boolean telemetryGroupReady;

    public TelemetryConsumer(
            StringRedisTemplate redisTemplate,
            TelemetryEventRepository repository,
            @Value("${analytics.redis.consumer-name:${spring.application.name:analytics}}") String consumerName) {
        this.redisTemplate = redisTemplate;
        this.repository = repository;
        this.consumerName = consumerName;
    }

    @PostConstruct
    void ensureConsumerGroups() {
        factsGroupReady = tryEnsureConsumerGroup(StreamNames.PLATFORM_FACTS);
        telemetryGroupReady = tryEnsureConsumerGroup(StreamNames.PLATFORM_TELEMETRY);
    }

    @Scheduled(fixedDelayString = "${analytics.redis.poll-delay-ms:1000}")
    void poll() {
        factsGroupReady = poll(StreamNames.PLATFORM_FACTS, factsGroupReady);
        telemetryGroupReady = poll(StreamNames.PLATFORM_TELEMETRY, telemetryGroupReady);
    }

    private boolean poll(String stream, boolean groupReady) {
        if (!groupReady) {
            groupReady = tryEnsureConsumerGroup(stream);
        }
        if (!groupReady) {
            return false;
        }

        List<MapRecord<String, Object, Object>> records;
        try {
            records = redisTemplate.opsForStream().read(
                    Consumer.from(GROUP, consumerName),
                    StreamReadOptions.empty().count(10),
                    StreamOffset.create(stream, ReadOffset.lastConsumed()));
        } catch (RedisConnectionFailureException e) {
            return false;
        } catch (DataAccessException e) {
            if (String.valueOf(e.getMessage()).contains("NOGROUP")) {
                return false;
            }
            throw e;
        }

        if (records == null || records.isEmpty()) {
            return true;
        }

        for (MapRecord<String, Object, Object> record : records) {
            handle(record);
        }
        return true;
    }

    private boolean tryEnsureConsumerGroup(String stream) {
        try {
            redisTemplate.opsForStream().createGroup(stream, ReadOffset.from("0-0"), GROUP);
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
            redisTemplate.opsForStream().add(stream, Map.of("bootstrap", "true"));
            redisTemplate.opsForStream().createGroup(stream, ReadOffset.from("0-0"), GROUP);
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
            repository.insert(envelope, envelope.payload().toString());
        }
        redisTemplate.opsForStream().acknowledge(record.getStream(), GROUP, record.getId());
    }
}
