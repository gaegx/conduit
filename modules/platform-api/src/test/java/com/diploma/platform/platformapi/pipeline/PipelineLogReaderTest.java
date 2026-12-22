package com.diploma.platform.platformapi.pipeline;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.diploma.platform.platformapi.pipeline.PipelineExecutionRepository.PipelineExecutionRow;
import com.diploma.platform.platformapi.pipeline.PipelineLogRepository.PipelineLogRow;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

@ExtendWith(MockitoExtension.class)
class PipelineLogReaderTest {

    @Mock
    private PipelineExecutionRepository executionRepository;

    @Mock
    private PipelineLogRepository logRepository;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private PipelineLogReader reader;

    @BeforeEach
    void setUp() {
        reader = new PipelineLogReader(executionRepository, logRepository);
    }

    @Test
    void returnsLogsForLatestExecutionInIdOrder() {
        UUID connectorId = UUID.randomUUID();
        UUID executionId = UUID.randomUUID();
        ObjectNode payload = objectMapper.createObjectNode().put("source", "connector-runner");
        Instant createdAt = Instant.parse("2026-12-20T12:00:00Z");
        when(executionRepository.findLatestByConnectorId(connectorId))
                .thenReturn(Optional.of(execution(executionId, connectorId)));
        when(logRepository.findByExecutionId(executionId, PipelineLogReader.MAX_LOGS)).thenReturn(List.of(
                row(1L, executionId, connectorId, "SANDBOX", "INFO", "starting", payload, createdAt),
                row(2L, executionId, connectorId, "TEST", "ERROR", "failed", null, createdAt.plusSeconds(1))));

        PipelineLogsResponse response = reader.findLatestLogs(connectorId);

        assertThat(response.executionId()).isEqualTo(executionId);
        assertThat(response.logs()).hasSize(2);
        assertThat(response.logs().get(0).id()).isEqualTo(1L);
        assertThat(response.logs().get(0).stage()).isEqualTo("SANDBOX");
        assertThat(response.logs().get(0).level()).isEqualTo("INFO");
        assertThat(response.logs().get(0).message()).isEqualTo("starting");
        assertThat(response.logs().get(0).createdAt()).isEqualTo(createdAt);
        assertThat(response.logs().get(0).payload().path("source").asText()).isEqualTo("connector-runner");
        assertThat(response.logs().get(1).id()).isEqualTo(2L);
        assertThat(response.logs().get(1).payload()).isNull();
        verify(logRepository).findByExecutionId(executionId, PipelineLogReader.MAX_LOGS);
    }

    @Test
    void throwsNotFoundWhenNoExecutionExists() {
        UUID connectorId = UUID.randomUUID();
        when(executionRepository.findLatestByConnectorId(connectorId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> reader.findLatestLogs(connectorId))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(ex -> {
                    ResponseStatusException status = (ResponseStatusException) ex;
                    assertThat(status.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(status.getReason()).isEqualTo("Pipeline execution not found");
                });
        verify(logRepository, never()).findByExecutionId(any(), anyInt());
    }

    @Test
    void throwsNotFoundWhenExecutionConnectorDoesNotMatch() {
        UUID connectorId = UUID.randomUUID();
        UUID otherConnectorId = UUID.randomUUID();
        UUID executionId = UUID.randomUUID();
        when(executionRepository.findLatestByConnectorId(connectorId))
                .thenReturn(Optional.of(execution(executionId, otherConnectorId)));

        assertThatThrownBy(() -> reader.findLatestLogs(connectorId))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(ex -> assertThat(((ResponseStatusException) ex).getStatusCode())
                        .isEqualTo(HttpStatus.NOT_FOUND));
        verify(logRepository, never()).findByExecutionId(any(), anyInt());
    }

    @Test
    void returnsEmptyLogsWhenExecutionHasNone() {
        UUID connectorId = UUID.randomUUID();
        UUID executionId = UUID.randomUUID();
        when(executionRepository.findLatestByConnectorId(connectorId))
                .thenReturn(Optional.of(execution(executionId, connectorId)));
        when(logRepository.findByExecutionId(executionId, PipelineLogReader.MAX_LOGS)).thenReturn(List.of());

        PipelineLogsResponse response = reader.findLatestLogs(connectorId);

        assertThat(response.executionId()).isEqualTo(executionId);
        assertThat(response.logs()).isEmpty();
    }

    private static PipelineExecutionRow execution(UUID executionId, UUID connectorId) {
        return new PipelineExecutionRow(
                executionId,
                connectorId,
                UUID.randomUUID(),
                "RUNNING",
                "SANDBOX",
                OffsetDateTime.parse("2026-12-20T12:00:00Z"),
                null);
    }

    private static PipelineLogRow row(
            long id,
            UUID executionId,
            UUID connectorId,
            String stage,
            String level,
            String message,
            JsonNode payload,
            Instant createdAt) {
        return new PipelineLogRow(id, executionId, connectorId, stage, level, message, payload, createdAt);
    }
}
