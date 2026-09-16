package com.realtimeai.analytics.ingest;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.realtimeai.common.messaging.EventEnvelope;
import com.realtimeai.common.messaging.StreamNames;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.connection.stream.StreamReadOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * MVP ingest: keep last N events in memory. ClickHouse writer comes next.
 */
@Component
public class TelemetryIngestConsumer {

    private static final Logger log = LoggerFactory.getLogger(TelemetryIngestConsumer.class);
    private static final int MAX = 500;

    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;
    private final List<EventEnvelope> buffer = Collections.synchronizedList(new ArrayList<>());

    private volatile String telemetryLastId = "0-0";
    private volatile String factsLastId = "0-0";

    public TelemetryIngestConsumer(StringRedisTemplate redis, ObjectMapper objectMapper) {
        this.redis = redis;
        this.objectMapper = objectMapper;
    }

    @PostConstruct
    void ensureStream() {
        try {
            if (Boolean.FALSE.equals(redis.hasKey(StreamNames.TELEMETRY))) {
                redis.opsForStream().add(StreamNames.TELEMETRY, Map.of("payload", "{\"type\":\"bootstrap\"}"));
            }
            if (Boolean.FALSE.equals(redis.hasKey(StreamNames.FACTS))) {
                redis.opsForStream().add(StreamNames.FACTS, Map.of("payload", "{\"type\":\"bootstrap\"}"));
            }
        } catch (Exception e) {
            log.warn("Redis not ready for analytics bootstrap: {}", e.getMessage());
        }
    }

    @Scheduled(fixedDelay = 1000)
    public void pollTelemetry() {
        telemetryLastId = poll(StreamNames.TELEMETRY, telemetryLastId);
        factsLastId = poll(StreamNames.FACTS, factsLastId);
    }

    private String poll(String stream, String fromId) {
        try {
            List<MapRecord<String, Object, Object>> records = redis.opsForStream().read(
                    StreamReadOptions.empty().block(Duration.ofMillis(100)).count(20),
                    StreamOffset.create(stream, ReadOffset.from(fromId))
            );
            if (records == null || records.isEmpty()) {
                return fromId;
            }
            String nextId = fromId;
            for (MapRecord<String, Object, Object> record : records) {
                nextId = record.getId().getValue();
                Object payload = record.getValue().get("payload");
                if (payload == null) {
                    continue;
                }
                EventEnvelope event = objectMapper.readValue(payload.toString(), EventEnvelope.class);
                if ("bootstrap".equals(event.type())) {
                    continue;
                }
                buffer.add(event);
                while (buffer.size() > MAX) {
                    buffer.removeFirst();
                }
                log.info("Ingested {} type={} executionId={}", stream, event.type(), event.executionId());
            }
            return nextId;
        } catch (Exception e) {
            log.debug("Analytics poll skipped: {}", e.getMessage());
            return fromId;
        }
    }

    public List<EventEnvelope> recent() {
        synchronized (buffer) {
            return List.copyOf(buffer);
        }
    }
}
