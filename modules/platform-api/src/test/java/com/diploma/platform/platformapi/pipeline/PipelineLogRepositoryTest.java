package com.diploma.platform.platformapi.pipeline;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.diploma.platform.platformapi.pipeline.PipelineLogRepository.PipelineLogRow;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

@ExtendWith(MockitoExtension.class)
class PipelineLogRepositoryTest {

    @Mock
    private JdbcTemplate jdbcTemplate;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private PipelineLogRepository repository;

    @BeforeEach
    void setUp() {
        repository = new PipelineLogRepository(jdbcTemplate, objectMapper);
    }

    @Test
    @SuppressWarnings("unchecked")
    void queriesPipelineLogsByExecutionOrderedByIdWithLimit() {
        UUID executionId = UUID.randomUUID();
        PipelineLogRow log = new PipelineLogRow(
                1L,
                executionId,
                UUID.randomUUID(),
                "SANDBOX",
                "INFO",
                "starting",
                null,
                Instant.parse("2026-12-20T12:00:00Z"));
        when(jdbcTemplate.query(anyString(), any(RowMapper.class), eq(executionId), eq(500)))
                .thenReturn(List.of(log));

        List<PipelineLogRow> rows = repository.findByExecutionId(executionId, 500);

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbcTemplate).query(sql.capture(), any(RowMapper.class), eq(executionId), eq(500));
        assertThat(sql.getValue()).containsIgnoringCase("FROM pipeline_logs");
        assertThat(sql.getValue()).containsIgnoringCase("WHERE execution_id = ?");
        assertThat(sql.getValue()).containsIgnoringCase("ORDER BY id DESC");
        assertThat(sql.getValue()).containsIgnoringCase("LIMIT");
        assertThat(sql.getValue()).containsIgnoringCase("ORDER BY id ASC");
        assertThat(rows).containsExactly(log);
    }
}
