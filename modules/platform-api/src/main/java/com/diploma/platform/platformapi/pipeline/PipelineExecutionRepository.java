package com.diploma.platform.platformapi.pipeline;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class PipelineExecutionRepository {

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    PipelineExecutionRepository(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    Optional<ConnectorVersionRef> findLatestVersion(UUID connectorId) {
        List<ConnectorVersionRef> rows = jdbcTemplate.query(
                """
                        SELECT id, connector_id, version_number, manifest_json::text AS manifest_json
                        FROM connector_versions
                        WHERE connector_id = ?
                        ORDER BY version_number DESC
                        LIMIT 1
                        """,
                this::mapConnectorVersion,
                connectorId);
        return rows.stream().findFirst();
    }

    PipelineExecutionRow createExecution(UUID connectorId, UUID versionId, String status, String currentStage) {
        UUID executionId = UUID.randomUUID();
        jdbcTemplate.update(
                """
                        INSERT INTO pipeline_executions (id, connector_id, version_id, status, current_stage)
                        VALUES (?, ?, ?, ?, ?)
                        """,
                executionId, connectorId, versionId, status, currentStage);

        return findExecution(executionId).orElseThrow();
    }

    void createStage(UUID executionId, String name, StageStatus status, OffsetDateTime startedAt,
            OffsetDateTime finishedAt) {
        jdbcTemplate.update(
                """
                        INSERT INTO pipeline_stages (id, execution_id, name, status, started_at, finished_at)
                        VALUES (?, ?, ?, ?, ?, ?)
                        """,
                UUID.randomUUID(), executionId, name, status.name(), startedAt, finishedAt);
    }

    Optional<PipelineExecutionRow> findLatestByConnectorId(UUID connectorId) {
        List<PipelineExecutionRow> rows = jdbcTemplate.query(
                """
                        SELECT id, connector_id, version_id, status, current_stage, created_at, finished_at
                        FROM pipeline_executions
                        WHERE connector_id = ?
                        ORDER BY created_at DESC, id DESC
                        LIMIT 1
                        """,
                this::mapExecution,
                connectorId);
        return rows.stream().findFirst();
    }

    List<PipelineStageRow> findStages(UUID executionId) {
        return jdbcTemplate.query(
                """
                        SELECT id, execution_id, name, status, started_at, finished_at
                        FROM pipeline_stages
                        WHERE execution_id = ?
                        ORDER BY CASE name
                            WHEN 'AI_GENERATE' THEN 1
                            WHEN 'VALIDATE' THEN 2
                            WHEN 'AI_REVIEW' THEN 3
                            WHEN 'BUILD' THEN 4
                            WHEN 'SANDBOX' THEN 5
                            WHEN 'TEST' THEN 6
                            ELSE 99
                        END
                        """,
                this::mapStage,
                executionId);
    }

    private Optional<PipelineExecutionRow> findExecution(UUID executionId) {
        List<PipelineExecutionRow> rows = jdbcTemplate.query(
                """
                        SELECT id, connector_id, version_id, status, current_stage, created_at, finished_at
                        FROM pipeline_executions
                        WHERE id = ?
                        """,
                this::mapExecution,
                executionId);
        return rows.stream().findFirst();
    }

    private PipelineExecutionRow mapExecution(ResultSet rs, int rowNum) throws SQLException {
        return new PipelineExecutionRow(
                UUID.fromString(rs.getString("id")),
                UUID.fromString(rs.getString("connector_id")),
                UUID.fromString(rs.getString("version_id")),
                rs.getString("status"),
                rs.getString("current_stage"),
                rs.getObject("created_at", OffsetDateTime.class),
                rs.getObject("finished_at", OffsetDateTime.class));
    }

    private PipelineStageRow mapStage(ResultSet rs, int rowNum) throws SQLException {
        return new PipelineStageRow(
                UUID.fromString(rs.getString("id")),
                UUID.fromString(rs.getString("execution_id")),
                rs.getString("name"),
                rs.getString("status"),
                rs.getObject("started_at", OffsetDateTime.class),
                rs.getObject("finished_at", OffsetDateTime.class));
    }

    private ConnectorVersionRef mapConnectorVersion(ResultSet rs, int rowNum) throws SQLException {
        try {
            return new ConnectorVersionRef(
                    UUID.fromString(rs.getString("id")),
                    UUID.fromString(rs.getString("connector_id")),
                    rs.getInt("version_number"),
                    objectMapper.readTree(rs.getString("manifest_json")));
        } catch (Exception ex) {
            throw new SQLException("Failed to read connector version manifest", ex);
        }
    }

    record ConnectorVersionRef(UUID versionId, UUID connectorId, int versionNumber, JsonNode manifest) {
    }

    record PipelineExecutionRow(UUID id, UUID connectorId, UUID versionId, String status, String currentStage,
            OffsetDateTime createdAt, OffsetDateTime finishedAt) {
    }

    record PipelineStageRow(UUID id, UUID executionId, String name, String status, OffsetDateTime startedAt,
            OffsetDateTime finishedAt) {
    }
}
