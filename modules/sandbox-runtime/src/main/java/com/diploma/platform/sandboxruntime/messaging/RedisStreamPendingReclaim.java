package com.diploma.platform.sandboxruntime.messaging;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.springframework.data.domain.Range;
import org.springframework.data.redis.connection.RedisStreamCommands;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.PendingMessage;
import org.springframework.data.redis.connection.stream.PendingMessages;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.core.StreamOperations;
import org.springframework.data.redis.core.StringRedisTemplate;

final class RedisStreamPendingReclaim {

    static final Duration DEFAULT_MIN_IDLE = Duration.ofSeconds(30);
    private static final long PENDING_SCAN_COUNT = 32;

    private RedisStreamPendingReclaim() {
    }

    static List<MapRecord<String, Object, Object>> claimIdle(
            StringRedisTemplate redisTemplate,
            String stream,
            String group,
            String consumerName,
            Duration minIdle) {
        StreamOperations<String, Object, Object> ops = redisTemplate.opsForStream();
        PendingMessages pending = ops.pending(stream, group, Range.unbounded(), PENDING_SCAN_COUNT);
        if (pending == null || pending.isEmpty()) {
            return List.of();
        }

        List<RecordId> ids = new ArrayList<>();
        for (PendingMessage message : pending) {
            Duration idle = message.getElapsedTimeSinceLastDelivery();
            if (idle != null && idle.compareTo(minIdle) >= 0) {
                ids.add(message.getId());
            }
        }
        if (ids.isEmpty()) {
            return List.of();
        }

        List<MapRecord<String, Object, Object>> claimed = ops.claim(
                stream,
                group,
                consumerName,
                RedisStreamCommands.XClaimOptions.minIdle(minIdle).ids(ids.toArray(RecordId[]::new)));
        return claimed == null ? List.of() : claimed;
    }
}
