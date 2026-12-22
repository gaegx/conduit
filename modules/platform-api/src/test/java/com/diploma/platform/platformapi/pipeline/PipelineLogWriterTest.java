package com.diploma.platform.platformapi.pipeline;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

@ExtendWith(MockitoExtension.class)
class PipelineLogWriterTest {

    @Mock
    private JdbcTemplate jdbcTemplate;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private PipelineLogWriter writer;

    @BeforeEach
    void setUp() {
        writer = new PipelineLogWriter(jdbcTemplate, objectMapper);
    }

    @Test
    void persistsLogAppendWhenExecutionExists() {
        UUID executionId = UUID.randomUUID();
        UUID connectorId = UUID.randomUUID();
        stubConnector(executionId, connectorId);

        ObjectNode payload = objectMapper.createObjectNode();
        payload.put("status", "running");
        payload.put("source", "connector-runner");
        writer.persist(executionId, "log.append", new PipelineLogEvent("SANDBOX", payload));

        ArgumentCaptor<Object> args = ArgumentCaptor.forClass(Object.class);
        verify(jdbcTemplate).update(anyString(), args.capture(), args.capture(), args.capture(), args.capture(),
                args.capture(), args.capture());
        assertThat(args.getAllValues().get(0)).isEqualTo(executionId);
        assertThat(args.getAllValues().get(1)).isEqualTo(connectorId);
        assertThat(args.getAllValues().get(2)).isEqualTo("SANDBOX");
        assertThat(args.getAllValues().get(3)).isEqualTo("INFO");
        assertThat(args.getAllValues().get(4)).isEqualTo("running");
        assertThat(args.getAllValues().get(5).toString()).contains("connector-runner");
    }

    @Test
    void persistsStageUpdatedWithErrorLevelOnFailure() {
        UUID executionId = UUID.randomUUID();
        UUID connectorId = UUID.randomUUID();
        stubConnector(executionId, connectorId);

        writer.persist(executionId, "stage.updated", new PipelineStageResponse("TEST", "FAILED"));

        ArgumentCaptor<Object> args = ArgumentCaptor.forClass(Object.class);
        verify(jdbcTemplate).update(anyString(), args.capture(), args.capture(), args.capture(), args.capture(),
                args.capture(), args.capture());
        assertThat(args.getAllValues().get(2)).isEqualTo("TEST");
        assertThat(args.getAllValues().get(3)).isEqualTo("ERROR");
        assertThat(args.getAllValues().get(4)).isEqualTo("Stage TEST FAILED");
    }

    @Test
    void skipsPersistWhenExecutionMissing() {
        UUID executionId = UUID.randomUUID();
        when(jdbcTemplate.query(anyString(), any(RowMapper.class), eq(executionId))).thenReturn(List.of());

        writer.persist(executionId, "log.append", new PipelineLogEvent("SANDBOX", Map.of("status", "running")));

        verify(jdbcTemplate, never()).update(anyString(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void ignoresUnrelatedEvents() {
        writer.persist(UUID.randomUUID(), "execution.finished", Map.of("status", "FAILED"));

        verify(jdbcTemplate, never()).query(anyString(), any(RowMapper.class), any());
        verify(jdbcTemplate, never()).update(anyString(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void redactsSecretFieldsFromPayload() {
        UUID executionId = UUID.randomUUID();
        UUID connectorId = UUID.randomUUID();
        stubConnector(executionId, connectorId);

        ObjectNode payload = objectMapper.createObjectNode();
        payload.put("status", "running");
        payload.put("apiKey", "super-secret-value");
        payload.put("password", "hunter2");
        writer.persist(executionId, "log.append", new PipelineLogEvent("SANDBOX", payload));

        ArgumentCaptor<Object> args = ArgumentCaptor.forClass(Object.class);
        verify(jdbcTemplate).update(anyString(), args.capture(), args.capture(), args.capture(), args.capture(),
                args.capture(), args.capture());
        String payloadJson = args.getAllValues().get(5).toString();
        assertThat(payloadJson).doesNotContain("super-secret-value");
        assertThat(payloadJson).doesNotContain("hunter2");
        assertThat(payloadJson).contains("***");
    }

    @SuppressWarnings("unchecked")
    private void stubConnector(UUID executionId, UUID connectorId) {
        when(jdbcTemplate.query(anyString(), any(RowMapper.class), eq(executionId))).thenReturn(List.of(connectorId));
    }
}
