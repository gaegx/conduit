package com.realtimeai.runtime.messaging;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.realtimeai.common.messaging.CommandTypes;
import com.realtimeai.common.messaging.EventEnvelope;
import com.realtimeai.common.messaging.FactTypes;
import com.realtimeai.common.messaging.StreamNames;
import com.realtimeai.runtime.instance.RuntimeInstanceEntity;
import com.realtimeai.runtime.instance.RuntimeInstanceRepository;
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
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Minimal Redis Streams consumer stub. Later: consumer group + ACK.
 */
@Component
public class CommandConsumer {

    private static final Logger log = LoggerFactory.getLogger(CommandConsumer.class);

    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;
    private final RuntimeInstanceRepository instances;
    private final FactPublisher factPublisher;

    private volatile String lastId = "0-0";

    public CommandConsumer(
            StringRedisTemplate redis,
            ObjectMapper objectMapper,
            RuntimeInstanceRepository instances,
            FactPublisher factPublisher
    ) {
        this.redis = redis;
        this.objectMapper = objectMapper;
        this.instances = instances;
        this.factPublisher = factPublisher;
    }

    @PostConstruct
    void ensureStream() {
        try {
            Boolean exists = redis.hasKey(StreamNames.COMMANDS);
            if (Boolean.FALSE.equals(exists)) {
                redis.opsForStream().add(
                        StreamNames.COMMANDS,
                        Map.of("payload", "{\"type\":\"bootstrap\"}")
                );
            }
        } catch (Exception e) {
            log.warn("Redis not ready yet for stream bootstrap: {}", e.getMessage());
        }
    }

    @Scheduled(fixedDelay = 1000)
    public void poll() {
        try {
            List<MapRecord<String, Object, Object>> records = redis.opsForStream().read(
                    StreamReadOptions.empty().block(Duration.ofMillis(200)).count(10),
                    StreamOffset.create(StreamNames.COMMANDS, ReadOffset.from(lastId))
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
                EventEnvelope command = objectMapper.readValue(payload.toString(), EventEnvelope.class);
                if ("bootstrap".equals(command.type())) {
                    continue;
                }
                handle(command);
            }
        } catch (Exception e) {
            log.debug("Command poll skipped: {}", e.getMessage());
        }
    }

    private void handle(EventEnvelope command) {
        log.info("Received command type={} executionId={}", command.type(), command.executionId());
        if (!CommandTypes.SANDBOX_START.equals(command.type()) && !CommandTypes.DEPLOY.equals(command.type())) {
            return;
        }

        String mode = CommandTypes.DEPLOY.equals(command.type()) ? "PRODUCTION" : "SANDBOX";
        Object modePayload = command.payload() == null ? null : command.payload().get("mode");
        if (modePayload != null) {
            mode = modePayload.toString();
        }

        RuntimeInstanceEntity instance = new RuntimeInstanceEntity();
        instance.setConnectorId(command.connectorId());
        instance.setExecutionId(command.executionId());
        instance.setVersionId(command.versionId());
        instance.setMode(mode);
        instance.setStatus("RUNNING");
        instance.setProcessRef("stub-" + Instant.now().toEpochMilli());
        instance.setLastHeartbeatAt(Instant.now());
        instances.save(instance);

        factPublisher.publishFact(EventEnvelope.of(
                FactTypes.SANDBOX_STARTED,
                command.connectorId(),
                command.executionId(),
                command.versionId(),
                command.stage(),
                Map.of("instanceId", instance.getId().toString(), "mode", mode)
        ));

        factPublisher.publishTelemetry(EventEnvelope.of(
                FactTypes.TELEMETRY_EVENT,
                command.connectorId(),
                command.executionId(),
                command.versionId(),
                command.stage(),
                Map.of("message", "sandbox stub started")
        ));

        factPublisher.publishFact(EventEnvelope.of(
                FactTypes.SANDBOX_FINISHED,
                command.connectorId(),
                command.executionId(),
                command.versionId(),
                command.stage(),
                Map.of("instanceId", instance.getId().toString(), "result", "SUCCESS")
        ));
    }
}
