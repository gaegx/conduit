package com.diploma.platform.platformapi.messaging;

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
import com.diploma.platform.platformapi.pipeline.PipelineService;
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
class FactConsumerTest {

    private static final String CONSUMER = "platform-api-1";
    private static final String STREAM = StreamNames.PLATFORM_FACTS;

    @Mock
    private StringRedisTemplate redisTemplate;

    @Mock
    private PipelineService pipelineService;

    @SuppressWarnings("unchecked")
    private final StreamOperations<String, Object, Object> streams = mock(StreamOperations.class);

    private FactConsumer consumer;

    @BeforeEach
    void setUp() {
        when(redisTemplate.opsForStream()).thenReturn(streams);
        consumer = new FactConsumer(redisTemplate, pipelineService, CONSUMER);
    }

    @Test
    void reclaimsIdlePendingRecordsThenProcessesThem() {
        MapRecord<String, Object, Object> claimed = factRecord("10-0", validPayload());
        stubGroupReady();
        stubPendingIdle(RecordId.of("10-0"), Duration.ofSeconds(45));
        when(streams.claim(
                eq(STREAM),
                eq(FactConsumer.GROUP),
                eq(CONSUMER),
                any(RedisStreamCommands.XClaimOptions.class)))
                .thenReturn(List.of(claimed));
        stubNoNewMessages();

        consumer.poll();

        verify(pipelineService).applyFact(any(EventEnvelope.class));
        verify(streams).acknowledge(STREAM, FactConsumer.GROUP, claimed.getId());
    }

    @Test
    void acksAfterSuccessfulProcessing() {
        MapRecord<String, Object, Object> record = factRecord("11-0", validPayload());
        stubGroupReady();
        stubNoPending();
        stubNewMessages(record);

        consumer.poll();

        verify(pipelineService).applyFact(any(EventEnvelope.class));
        verify(streams).acknowledge(STREAM, FactConsumer.GROUP, record.getId());
    }

    @Test
    void doesNotAckWhenHandlerFails() {
        MapRecord<String, Object, Object> record = factRecord("12-0", validPayload());
        stubGroupReady();
        stubNoPending();
        stubNewMessages(record);
        doThrow(new IllegalStateException("pipeline down")).when(pipelineService).applyFact(any());

        consumer.poll();

        verify(pipelineService).applyFact(any(EventEnvelope.class));
        verify(streams, never()).acknowledge(anyString(), anyString(), any(RecordId.class));
    }

    private void stubGroupReady() {
        when(streams.createGroup(eq(STREAM), any(), eq(FactConsumer.GROUP))).thenReturn(FactConsumer.GROUP);
    }

    private void stubNoPending() {
        when(streams.pending(eq(STREAM), eq(FactConsumer.GROUP), any(Range.class), anyLong()))
                .thenReturn(new PendingMessages(FactConsumer.GROUP, List.of()));
    }

    private void stubPendingIdle(RecordId id, Duration idle) {
        PendingMessage pending = new PendingMessage(
                id,
                Consumer.from(FactConsumer.GROUP, "dead-consumer"),
                idle,
                1L);
        when(streams.pending(eq(STREAM), eq(FactConsumer.GROUP), any(Range.class), anyLong()))
                .thenReturn(new PendingMessages(FactConsumer.GROUP, List.of(pending)));
    }

    private void stubNoNewMessages() {
        when(streams.read(any(Consumer.class), any(StreamReadOptions.class), any(StreamOffset.class)))
                .thenReturn(List.of());
    }

    private void stubNewMessages(MapRecord<String, Object, Object> record) {
        when(streams.read(any(Consumer.class), any(StreamReadOptions.class), any(StreamOffset.class)))
                .thenReturn(List.of(record));
    }

    private static MapRecord<String, Object, Object> factRecord(String id, String payload) {
        return StreamRecords.<String, Object, Object>mapBacked(Map.of("payload", payload))
                .withStreamKey(STREAM)
                .withId(RecordId.of(id));
    }

    private static String validPayload() {
        return EventEnvelopeJson.toJson(new EventEnvelope(
                UUID.randomUUID().toString(),
                EventType.SANDBOX_FINISHED,
                "connector-1",
                "execution-1",
                "version-1",
                PipelineStageName.SANDBOX,
                Instant.parse("2026-09-14T12:00:00Z"),
                JsonNodeFactory.instance.objectNode()));
    }
}
