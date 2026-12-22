package com.diploma.platform.analytics.ingest;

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

import com.diploma.platform.analytics.ch.TelemetryEventRepository;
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
class TelemetryConsumerTest {

    private static final String CONSUMER = "analytics-1";
    private static final String STREAM = StreamNames.PLATFORM_FACTS;

    @Mock
    private StringRedisTemplate redisTemplate;

    @Mock
    private TelemetryEventRepository repository;

    @SuppressWarnings("unchecked")
    private final StreamOperations<String, Object, Object> streams = mock(StreamOperations.class);

    private TelemetryConsumer consumer;

    @BeforeEach
    void setUp() {
        when(redisTemplate.opsForStream()).thenReturn(streams);
        consumer = new TelemetryConsumer(redisTemplate, repository, CONSUMER);
    }

    @Test
    void reclaimsIdlePendingRecordsThenProcessesThem() {
        MapRecord<String, Object, Object> claimed = telemetryRecord("40-0", validPayload());
        stubGroupsReady();
        stubPendingIdle(STREAM, RecordId.of("40-0"), Duration.ofSeconds(45));
        stubNoPending(StreamNames.PLATFORM_TELEMETRY);
        when(streams.claim(
                eq(STREAM),
                eq(TelemetryConsumer.GROUP),
                eq(CONSUMER),
                any(RedisStreamCommands.XClaimOptions.class)))
                .thenReturn(List.of(claimed));
        stubNoNewMessages();

        consumer.poll();

        verify(repository).insert(any(EventEnvelope.class), anyString());
        verify(streams).acknowledge(STREAM, TelemetryConsumer.GROUP, claimed.getId());
    }

    @Test
    void acksAfterSuccessfulProcessing() {
        MapRecord<String, Object, Object> record = telemetryRecord("41-0", validPayload());
        stubGroupsReady();
        stubNoPending(STREAM);
        stubNoPending(StreamNames.PLATFORM_TELEMETRY);
        when(streams.read(any(Consumer.class), any(StreamReadOptions.class), any(StreamOffset.class)))
                .thenAnswer(invocation -> {
                    StreamOffset<?> offset = invocation.getArgument(2);
                    if (STREAM.equals(offset.getKey())) {
                        return List.of(record);
                    }
                    return List.of();
                });

        consumer.poll();

        verify(repository).insert(any(EventEnvelope.class), anyString());
        verify(streams).acknowledge(STREAM, TelemetryConsumer.GROUP, record.getId());
    }

    @Test
    void skipsTelemetryMirroredOntoFactsStream() {
        MapRecord<String, Object, Object> mirrored = telemetryRecord("43-0", telemetryPayload());
        stubGroupsReady();
        stubNoPending(STREAM);
        stubNoPending(StreamNames.PLATFORM_TELEMETRY);
        when(streams.read(any(Consumer.class), any(StreamReadOptions.class), any(StreamOffset.class)))
                .thenAnswer(invocation -> {
                    StreamOffset<?> offset = invocation.getArgument(2);
                    if (STREAM.equals(offset.getKey())) {
                        return List.of(mirrored);
                    }
                    return List.of();
                });

        consumer.poll();

        verify(repository, never()).insert(any(EventEnvelope.class), anyString());
        verify(streams).acknowledge(STREAM, TelemetryConsumer.GROUP, mirrored.getId());
    }

    @Test
    void storesTelemetryFromTelemetryStream() {
        MapRecord<String, Object, Object> record = StreamRecords.<String, Object, Object>mapBacked(
                        Map.of("payload", telemetryPayload()))
                .withStreamKey(StreamNames.PLATFORM_TELEMETRY)
                .withId(RecordId.of("44-0"));
        stubGroupsReady();
        stubNoPending(STREAM);
        stubNoPending(StreamNames.PLATFORM_TELEMETRY);
        when(streams.read(any(Consumer.class), any(StreamReadOptions.class), any(StreamOffset.class)))
                .thenAnswer(invocation -> {
                    StreamOffset<?> offset = invocation.getArgument(2);
                    if (StreamNames.PLATFORM_TELEMETRY.equals(offset.getKey())) {
                        return List.of(record);
                    }
                    return List.of();
                });

        consumer.poll();

        verify(repository).insert(any(EventEnvelope.class), anyString());
        verify(streams).acknowledge(StreamNames.PLATFORM_TELEMETRY, TelemetryConsumer.GROUP, record.getId());
    }

    @Test
    void doesNotAckWhenHandlerFails() {
        MapRecord<String, Object, Object> record = telemetryRecord("42-0", validPayload());
        stubGroupsReady();
        stubNoPending(STREAM);
        stubNoPending(StreamNames.PLATFORM_TELEMETRY);
        when(streams.read(any(Consumer.class), any(StreamReadOptions.class), any(StreamOffset.class)))
                .thenAnswer(invocation -> {
                    StreamOffset<?> offset = invocation.getArgument(2);
                    if (STREAM.equals(offset.getKey())) {
                        return List.of(record);
                    }
                    return List.of();
                });
        doThrow(new IllegalStateException("clickhouse down")).when(repository).insert(any(), anyString());

        consumer.poll();

        verify(repository).insert(any(EventEnvelope.class), anyString());
        verify(streams, never()).acknowledge(anyString(), anyString(), any(RecordId.class));
    }

    private void stubGroupsReady() {
        when(streams.createGroup(eq(STREAM), any(), eq(TelemetryConsumer.GROUP))).thenReturn(TelemetryConsumer.GROUP);
        when(streams.createGroup(eq(StreamNames.PLATFORM_TELEMETRY), any(), eq(TelemetryConsumer.GROUP)))
                .thenReturn(TelemetryConsumer.GROUP);
    }

    private void stubNoPending(String stream) {
        when(streams.pending(eq(stream), eq(TelemetryConsumer.GROUP), any(Range.class), anyLong()))
                .thenReturn(new PendingMessages(TelemetryConsumer.GROUP, List.of()));
    }

    private void stubPendingIdle(String stream, RecordId id, Duration idle) {
        PendingMessage pending = new PendingMessage(
                id,
                Consumer.from(TelemetryConsumer.GROUP, "dead-consumer"),
                idle,
                1L);
        when(streams.pending(eq(stream), eq(TelemetryConsumer.GROUP), any(Range.class), anyLong()))
                .thenReturn(new PendingMessages(TelemetryConsumer.GROUP, List.of(pending)));
    }

    private void stubNoNewMessages() {
        when(streams.read(any(Consumer.class), any(StreamReadOptions.class), any(StreamOffset.class)))
                .thenReturn(List.of());
    }

    private static MapRecord<String, Object, Object> telemetryRecord(String id, String payload) {
        return StreamRecords.<String, Object, Object>mapBacked(Map.of("payload", payload))
                .withStreamKey(STREAM)
                .withId(RecordId.of(id));
    }

    private static String telemetryPayload() {
        return EventEnvelopeJson.toJson(new EventEnvelope(
                UUID.randomUUID().toString(),
                EventType.TELEMETRY_EVENT,
                "connector-1",
                "execution-1",
                "version-1",
                PipelineStageName.SANDBOX,
                Instant.parse("2026-09-14T12:00:00Z"),
                JsonNodeFactory.instance.objectNode()));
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
