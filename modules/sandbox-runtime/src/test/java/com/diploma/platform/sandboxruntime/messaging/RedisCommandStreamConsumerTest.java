package com.diploma.platform.sandboxruntime.messaging;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.diploma.platform.events.EventEnvelope;
import com.diploma.platform.events.EventEnvelopeJson;
import com.diploma.platform.events.EventType;
import com.diploma.platform.events.PipelineStageName;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Range;
import org.springframework.data.redis.connection.RedisStreamCommands;
import org.springframework.data.redis.connection.stream.Consumer;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.PendingMessage;
import org.springframework.data.redis.connection.stream.PendingMessages;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.connection.stream.StreamReadOptions;
import org.springframework.data.redis.connection.stream.StreamRecords;
import org.springframework.data.redis.core.StreamOperations;
import org.springframework.data.redis.core.StringRedisTemplate;

@ExtendWith(MockitoExtension.class)
class RedisCommandStreamConsumerTest {

    private static final String CONSUMER = "sandbox-runtime-1";
    private static final String STREAM = StreamNames.PLATFORM_COMMANDS;

    @Mock
    private StringRedisTemplate redisTemplate;

    @Mock
    private CommandConsumer commandConsumer;

    @SuppressWarnings("unchecked")
    private final StreamOperations<String, Object, Object> streams = mock(StreamOperations.class);

    private RedisCommandStreamConsumer consumer;

    @BeforeEach
    void setUp() {
        when(redisTemplate.opsForStream()).thenReturn(streams);
        consumer = new RedisCommandStreamConsumer(redisTemplate, commandConsumer, CONSUMER);
    }

    @Test
    void reclaimsIdlePendingRecordsThenProcessesThem() {
        MapRecord<String, Object, Object> claimed = commandRecord("20-0", validPayload());
        stubPendingIdle(RecordId.of("20-0"), Duration.ofSeconds(45));
        when(streams.claim(
                eq(STREAM),
                eq(RedisCommandStreamConsumer.GROUP),
                eq(CONSUMER),
                any(RedisStreamCommands.XClaimOptions.class)))
                .thenReturn(List.of(claimed));
        stubNoNewMessages();

        consumer.poll();

        verify(commandConsumer).onMessage(any(EventEnvelope.class));
        verify(streams).acknowledge(STREAM, RedisCommandStreamConsumer.GROUP, claimed.getId());
    }

    @Test
    void acksAfterSuccessfulProcessing() {
        MapRecord<String, Object, Object> record = commandRecord("21-0", validPayload());
        stubNoPending();
        stubNewMessages(record);

        consumer.poll();

        verify(commandConsumer).onMessage(any(EventEnvelope.class));
        verify(streams).acknowledge(STREAM, RedisCommandStreamConsumer.GROUP, record.getId());
    }

    @Test
    void doesNotAckWhenHandlerFails() {
        MapRecord<String, Object, Object> record = commandRecord("22-0", validPayload());
        stubNoPending();
        stubNewMessages(record);
        doThrow(new IllegalStateException("sandbox failed")).when(commandConsumer).onMessage(any());

        consumer.poll();

        verify(commandConsumer).onMessage(any(EventEnvelope.class));
        verify(streams, never()).acknowledge(anyString(), anyString(), any(RecordId.class));
    }

    private void stubNoPending() {
        when(streams.pending(eq(STREAM), eq(RedisCommandStreamConsumer.GROUP), any(Range.class), anyLong()))
                .thenReturn(new PendingMessages(RedisCommandStreamConsumer.GROUP, List.of()));
    }

    private void stubPendingIdle(RecordId id, Duration idle) {
        PendingMessage pending = new PendingMessage(
                id,
                Consumer.from(RedisCommandStreamConsumer.GROUP, "dead-consumer"),
                idle,
                1L);
        when(streams.pending(eq(STREAM), eq(RedisCommandStreamConsumer.GROUP), any(Range.class), anyLong()))
                .thenReturn(new PendingMessages(RedisCommandStreamConsumer.GROUP, List.of(pending)));
    }

    private void stubNoNewMessages() {
        when(streams.read(any(Consumer.class), any(StreamReadOptions.class), any(StreamOffset.class)))
                .thenReturn(List.of());
    }

    private void stubNewMessages(MapRecord<String, Object, Object> record) {
        when(streams.read(any(Consumer.class), any(StreamReadOptions.class), any(StreamOffset.class)))
                .thenReturn(List.of(record));
    }

    private static MapRecord<String, Object, Object> commandRecord(String id, String payload) {
        return StreamRecords.<String, Object, Object>mapBacked(Map.of("payload", payload))
                .withStreamKey(STREAM)
                .withId(RecordId.of(id));
    }

    private static String validPayload() {
        return EventEnvelopeJson.toJson(new EventEnvelope(
                UUID.randomUUID().toString(),
                EventType.SANDBOX_START,
                "connector-1",
                "execution-1",
                "version-1",
                PipelineStageName.SANDBOX,
                Instant.parse("2026-09-14T12:00:00Z"),
                JsonNodeFactory.instance.objectNode()));
    }
}
