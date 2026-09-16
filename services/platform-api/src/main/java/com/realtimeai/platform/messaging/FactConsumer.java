package com.realtimeai.platform.messaging;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.realtimeai.common.messaging.EventEnvelope;
import com.realtimeai.common.messaging.FactTypes;
import com.realtimeai.common.messaging.StreamNames;
import com.realtimeai.platform.pipeline.PipelineService;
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
import java.util.List;
import java.util.Map;

/**
 * Facts from sandbox-runtime → update Postgres pipeline SoT → SSE.
 */
@Component
public class FactConsumer {

    private static final Logger log = LoggerFactory.getLogger(FactConsumer.class);

    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;
    private final PipelineService pipelineService;

    private volatile String lastId = "0-0";

    public FactConsumer(
            StringRedisTemplate redis,
            ObjectMapper objectMapper,
            PipelineService pipelineService
    ) {
        this.redis = redis;
        this.objectMapper = objectMapper;
        this.pipelineService = pipelineService;
    }

    @PostConstruct
    void ensureStream() {
        try {
            if (Boolean.FALSE.equals(redis.hasKey(StreamNames.FACTS))) {
                redis.opsForStream().add(StreamNames.FACTS, Map.of("payload", "{\"type\":\"bootstrap\"}"));
            }
        } catch (Exception e) {
            log.warn("Redis not ready for facts bootstrap: {}", e.getMessage());
        }
    }

    @Scheduled(fixedDelay = 1000)
    public void poll() {
        try {
            List<MapRecord<String, Object, Object>> records = redis.opsForStream().read(
                    StreamReadOptions.empty().block(Duration.ofMillis(200)).count(20),
                    StreamOffset.create(StreamNames.FACTS, ReadOffset.from(lastId))
            );
            if (records == null || records.isEmpty()) {
                return;
            }
            for (MapRecord<String, Object, Object> record : records) {
                lastId = record.getId().getValue();
                Object payload = record.getValue().get("payload");
                if (payload == null) {
                    continue;
                }
                EventEnvelope fact = objectMapper.readValue(payload.toString(), EventEnvelope.class);
                if ("bootstrap".equals(fact.type()) || FactTypes.TELEMETRY_EVENT.equals(fact.type())
                        || FactTypes.TELEMETRY_METRIC.equals(fact.type())) {
                    continue;
                }
                pipelineService.applyFact(fact);
            }
        } catch (Exception e) {
            log.debug("Fact poll skipped: {}", e.getMessage());
        }
    }
}
