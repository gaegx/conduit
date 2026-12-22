package com.diploma.platform.platformapi.pipeline;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class PipelineLogRepository {

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    PipelineLogRepository(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    List<PipelineLogRow> findByExecutionId(UUID executionId, int limit) {
        return jdbcTemplate.query(
                """
                        SELECT * FROM (
                            SELECT id, execution_id, connector_id, stage, level, message,
                                   payload_json::text AS payload_json, created_at
                            FROM pipeline_logs
                            WHERE execution_id = ?
                            ORDER BY id DESC
                            LIMIT ?
                        ) latest
                        ORDER BY id ASC
                        """,
                this::mapLog,
                executionId,
                limit);
    }

    private PipelineLogRow mapLog(ResultSet rs, int rowNum) throws SQLException {
        JsonNode payload = null;
        String payloadRaw = rs.getString("payload_json");
        if (payloadRaw != null && !payloadRaw.isBlank()) {
            try {
                payload = objectMapper.readTree(payloadRaw);
                if (payload != null && payload.isNull()) {
                    payload = null;
                }
            } catch (Exception e) {
                throw new SQLException("Failed to parse pipeline log payload_json", e);
            }
        }
        OffsetDateTime createdAt = rs.getObject("created_at", OffsetDateTime.class);
        Instant createdAtInstant = createdAt == null ? null : createdAt.toInstant();
        return new PipelineLogRow(
                rs.getLong("id"),
                UUID.fromString(rs.getString("execution_id")),
                UUID.fromString(rs.getString("connector_id")),
                rs.getString("stage"),
                rs.getString("level"),
                rs.getString("message"),
                payload,
                createdAtInstant);
    }

    record PipelineLogRow(
            long id,
            UUID executionId,
            UUID connectorId,
            String stage,
            String level,
            String message,
            JsonNode payload,
            Instant createdAt) {
    }
}
