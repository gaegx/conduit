package com.diploma.platform.platformapi.pipeline;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class PipelineExecutionRepository {

    private static final Pattern PARAM_PLACEHOLDER = Pattern.compile("\\{\\{params\\.([A-Za-z0-9_]+)\\}\\}");

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    PipelineExecutionRepository(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    public Optional<ConnectorVersionRef> findLatestVersion(UUID connectorId) {
        List<ConnectorVersionRef> rows = jdbcTemplate.query(
                """
                        SELECT id, connector_id, version_number, manifest_json::text AS manifest_json,
                               content_digest, artifact_uri,
                               research_input_json::text AS research_input_json,
                               research_status, research_result_uri,
                               research_api_model_digest, research_manifest_digest
                        FROM connector_versions
                        WHERE connector_id = ?
                        ORDER BY version_number DESC
                        LIMIT 1
                        """,
                this::mapConnectorVersion,
                connectorId);
        return rows.stream().findFirst();
    }

    public Optional<ConnectorVersionRef> findVersion(UUID versionId) {
        List<ConnectorVersionRef> rows = jdbcTemplate.query(
                """
                        SELECT id, connector_id, version_number, manifest_json::text AS manifest_json,
                               content_digest, artifact_uri,
                               research_input_json::text AS research_input_json,
                               research_status, research_result_uri,
                               research_api_model_digest, research_manifest_digest
                        FROM connector_versions
                        WHERE id = ?
                        """,
                this::mapConnectorVersion,
                versionId);
        return rows.stream().findFirst();
    }

    public void updateResearchState(
            UUID versionId,
            String researchStatus,
            String researchResultUri,
            String apiModelDigest,
            String manifestDigest,
            JsonNode researchInput) {
        jdbcTemplate.update(
                """
                        UPDATE connector_versions
                        SET research_status = ?,
                            research_result_uri = ?,
                            research_api_model_digest = ?,
                            research_manifest_digest = ?,
                            research_input_json = COALESCE(?::jsonb, research_input_json)
                        WHERE id = ?
                        """,
                researchStatus,
                researchResultUri,
                apiModelDigest,
                manifestDigest,
                researchInput == null || researchInput.isNull() ? null : researchInput.toString(),
                versionId);
    }

    public void mergeParamsHints(UUID versionId, JsonNode paramsHints) {
        jdbcTemplate.update(
                """
                        UPDATE connector_versions
                        SET research_input_json = jsonb_set(
                            COALESCE(research_input_json, '{}'::jsonb),
                            '{paramsHints}',
                            COALESCE(research_input_json->'paramsHints', '{}'::jsonb) || ?::jsonb,
                            true)
                        WHERE id = ?
                        """,
                paramsHints.toString(),
                versionId);
    }

    public void mergeResearchInput(UUID versionId, JsonNode researchInput) {
        jdbcTemplate.update(
                """
                        UPDATE connector_versions
                        SET research_input_json = ?::jsonb,
                            research_status = 'RUNNING'
                        WHERE id = ?
                        """,
                researchInput.toString(),
                versionId);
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

    public Optional<JsonNode> latestWaitingResearch(UUID connectorId) {
        Optional<PipelineExecutionRow> execution = findLatestByConnectorId(connectorId);
        if (execution.isEmpty() || !"WAITING_INPUT".equals(execution.get().status())) {
            return Optional.empty();
        }
        return findStageResult(execution.get().id(), "RESEARCH");
    }

    public Optional<String> latestFailureSummary(UUID connectorId) {
        Optional<PipelineExecutionRow> execution = findLatestByConnectorId(connectorId);
        if (execution.isEmpty() || !"FAILED".equals(execution.get().status())) {
            return Optional.empty();
        }
        for (PipelineStageRow stage : findStages(execution.get().id())) {
            if (stage.errorSummary() != null && !stage.errorSummary().isBlank()) {
                return Optional.of(stage.errorSummary());
            }
        }
        return Optional.of("FAILED");
    }

    public Optional<PipelineExecutionRow> findLatestByConnectorId(UUID connectorId) {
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
                        SELECT id, execution_id, name, status, started_at, finished_at,
                               result_json::text AS result_json, error_summary
                        FROM pipeline_stages
                        WHERE execution_id = ?
                        ORDER BY CASE name
                            WHEN 'RESEARCH' THEN 0
                            WHEN 'AI_GENERATE' THEN 1
                            WHEN 'VALIDATE' THEN 2
                            WHEN 'AI_REVIEW' THEN 3
                            WHEN 'BUILD' THEN 4
                            WHEN 'SANDBOX' THEN 5
                            WHEN 'TEST' THEN 6
                            WHEN 'ANALYZE' THEN 7
                            WHEN 'QUALITY_GATES' THEN 8
                            WHEN 'APPROVAL' THEN 9
                            WHEN 'DEPLOY' THEN 10
                            WHEN 'RUNNING' THEN 11
                            ELSE 99
                        END
                        """,
                this::mapStage,
                executionId);
    }

    Optional<JsonNode> findStageResult(UUID executionId, String stageName) {
        List<JsonNode> rows = jdbcTemplate.query(
                """
                        SELECT result_json::text AS result_json
                        FROM pipeline_stages
                        WHERE execution_id = ? AND name = ?
                        """,
                (rs, rowNum) -> {
                    String raw = rs.getString("result_json");
                    if (raw == null || raw.isBlank()) {
                        return null;
                    }
                    try {
                        return objectMapper.readTree(raw);
                    } catch (Exception e) {
                        throw new SQLException("Failed to parse stage result_json", e);
                    }
                },
                executionId,
                stageName);
        return rows.stream().filter(node -> node != null && !node.isNull()).findFirst();
    }

    public void updateExecution(UUID executionId, String status, String currentStage, OffsetDateTime finishedAt) {
        jdbcTemplate.update(
                """
                        UPDATE pipeline_executions
                        SET status = ?, current_stage = ?, finished_at = ?
                        WHERE id = ?
                        """,
                status, currentStage, finishedAt, executionId);
    }

    public void updateStageStatus(UUID executionId, String name, StageStatus status, OffsetDateTime startedAt,
            OffsetDateTime finishedAt) {
        // PostgreSQL UPDATE SET expressions see the original row, so duration uses bound timestamps
        // rather than the finished_at/started_at columns being assigned in this statement.
        jdbcTemplate.update(
                """
                        UPDATE pipeline_stages
                        SET status = ?,
                            started_at = COALESCE(started_at, ?),
                            finished_at = ?,
                            duration_ms = CASE
                                WHEN ?::timestamptz IS NOT NULL AND COALESCE(started_at, ?::timestamptz) IS NOT NULL
                                THEN (EXTRACT(EPOCH FROM (?::timestamptz - COALESCE(started_at, ?::timestamptz))) * 1000)::bigint
                                ELSE duration_ms
                            END
                        WHERE execution_id = ? AND name = ?
                        """,
                status.name(), startedAt, finishedAt, finishedAt, startedAt, finishedAt, startedAt, executionId, name);
    }

    void updateStagePayload(UUID executionId, String name, JsonNode result, String logRef) {
        jdbcTemplate.update(
                """
                        UPDATE pipeline_stages
                        SET result_json = ?::jsonb,
                            log_ref = COALESCE(?, log_ref)
                        WHERE execution_id = ? AND name = ?
                        """,
                result == null ? null : result.toString(), logRef, executionId, name);
    }

    void resetStagesAfterResearch(UUID executionId) {
        jdbcTemplate.update(
                """
                        UPDATE pipeline_stages
                        SET status = 'PENDING',
                            started_at = NULL,
                            finished_at = NULL,
                            duration_ms = NULL,
                            error_summary = NULL,
                            result_json = NULL,
                            log_ref = NULL
                        WHERE execution_id = ? AND name <> 'RESEARCH'
                        """,
                executionId);
        jdbcTemplate.update(
                """
                        UPDATE pipeline_stages
                        SET error_summary = NULL,
                            result_json = NULL,
                            finished_at = NULL
                        WHERE execution_id = ? AND name = 'RESEARCH'
                        """,
                executionId);
    }

    void updateStageFailure(UUID executionId, String name, String errorSummary, OffsetDateTime finishedAt) {
        jdbcTemplate.update(
                """
                        UPDATE pipeline_stages
                        SET status = ?,
                            started_at = COALESCE(started_at, ?),
                            finished_at = ?,
                            duration_ms = CASE
                                WHEN ?::timestamptz IS NOT NULL AND COALESCE(started_at, ?::timestamptz) IS NOT NULL
                                THEN (EXTRACT(EPOCH FROM (?::timestamptz - COALESCE(started_at, ?::timestamptz))) * 1000)::bigint
                                ELSE duration_ms
                            END,
                            error_summary = ?
                        WHERE execution_id = ? AND name = ?
                        """,
                StageStatus.FAILED.name(),
                finishedAt,
                finishedAt,
                finishedAt,
                finishedAt,
                finishedAt,
                finishedAt,
                errorSummary,
                executionId,
                name);
    }

    public void activateDeployment(UUID connectorId, UUID versionId) {
        jdbcTemplate.update(
                """
                        UPDATE deployments
                        SET status = 'INACTIVE'
                        WHERE connector_id = ? AND status = 'ACTIVE'
                        """,
                connectorId);

        int updated = jdbcTemplate.update(
                """
                        UPDATE deployments
                        SET status = 'ACTIVE'
                        WHERE connector_id = ? AND version_id = ?
                        """,
                connectorId, versionId);
        if (updated == 0) {
            jdbcTemplate.update(
                    """
                            INSERT INTO deployments (id, connector_id, version_id, status)
                            VALUES (?, ?, ?, 'ACTIVE')
                            """,
                    UUID.randomUUID(), connectorId, versionId);
        }
    }

    public Optional<PipelineExecutionRow> findExecution(UUID executionId) {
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
        JsonNode result = null;
        String resultRaw = rs.getString("result_json");
        if (resultRaw != null && !resultRaw.isBlank()) {
            try {
                result = objectMapper.readTree(resultRaw);
            } catch (Exception e) {
                throw new SQLException("Failed to parse stage result_json", e);
            }
        }
        return new PipelineStageRow(
                UUID.fromString(rs.getString("id")),
                UUID.fromString(rs.getString("execution_id")),
                rs.getString("name"),
                rs.getString("status"),
                rs.getObject("started_at", OffsetDateTime.class),
                rs.getObject("finished_at", OffsetDateTime.class),
                result,
                rs.getString("error_summary"));
    }

    private ConnectorVersionRef mapConnectorVersion(ResultSet rs, int rowNum) throws SQLException {
        try {
            String researchInputRaw = rs.getString("research_input_json");
            JsonNode researchInput = researchInputRaw == null || researchInputRaw.isBlank()
                    ? null
                    : objectMapper.readTree(researchInputRaw);
            return new ConnectorVersionRef(
                    UUID.fromString(rs.getString("id")),
                    UUID.fromString(rs.getString("connector_id")),
                    rs.getInt("version_number"),
                    objectMapper.readTree(rs.getString("manifest_json")),
                    rs.getString("content_digest"),
                    rs.getString("artifact_uri"),
                    researchInput,
                    rs.getString("research_status"),
                    rs.getString("research_result_uri"),
                    rs.getString("research_api_model_digest"),
                    rs.getString("research_manifest_digest"));
        } catch (Exception ex) {
            throw new SQLException("Failed to read connector version manifest", ex);
        }
    }

    public record ConnectorVersionRef(
            UUID versionId,
            UUID connectorId,
            int versionNumber,
            JsonNode manifest,
            String contentDigest,
            String artifactUri,
            JsonNode researchInput,
            String researchStatus,
            String researchResultUri,
            String researchApiModelDigest,
            String researchManifestDigest) {
        public boolean needsResearch() {
            if (researchInput == null || researchInput.isNull() || researchInput.isMissingNode()) {
                return false;
            }
            if (researchInput.path("manualEdit").asBoolean(false)) {
                return false;
            }
            if (!"SUCCESS".equalsIgnoreCase(researchStatus)) {
                return true;
            }
            return hasUnresolvedParams(manifest, researchInput.path("paramsHints"))
                    || mapsUnrequestedSection(manifest);
        }

        private static boolean mapsUnrequestedSection(JsonNode manifest) {
            if (manifest == null || manifest.isNull() || manifest.isMissingNode()) {
                return false;
            }
            JsonNode query = manifest.path("spec").path("source").path("query");
            JsonNode fields = manifest.path("spec").path("map").path("fields");
            if (!query.isObject() || !fields.isObject()) {
                return false;
            }
            boolean current = !query.path("current").asText("").isBlank();
            boolean hourly = !query.path("hourly").asText("").isBlank();
            boolean daily = !query.path("daily").asText("").isBlank();
            boolean minutely = !query.path("minutely_15").asText("").isBlank();
            if (!current && !hourly && !daily && !minutely) {
                return false;
            }
            var entries = fields.fields();
            while (entries.hasNext()) {
                String path = entries.next().getValue().asText("");
                if (path.startsWith("$.hourly.") && !hourly) {
                    return true;
                }
                if (path.startsWith("$.daily.") && !daily) {
                    return true;
                }
                if (path.startsWith("$.minutely_15.") && !minutely) {
                    return true;
                }
                if (path.startsWith("$.current.") && !current) {
                    return true;
                }
            }
            return false;
        }

        private static boolean hasUnresolvedParams(JsonNode manifest, JsonNode params) {
            if (manifest == null || manifest.isNull() || manifest.isMissingNode()) {
                return false;
            }
            Matcher matcher = PARAM_PLACEHOLDER.matcher(manifest.toString());
            while (matcher.find()) {
                String name = matcher.group(1);
                if (params == null || !params.isObject() || params.path(name).asText("").isBlank()) {
                    return true;
                }
            }
            return false;
        }
    }

    public record PipelineExecutionRow(UUID id, UUID connectorId, UUID versionId, String status, String currentStage,
            OffsetDateTime createdAt, OffsetDateTime finishedAt) {
    }

    record PipelineStageRow(
            UUID id,
            UUID executionId,
            String name,
            String status,
            OffsetDateTime startedAt,
            OffsetDateTime finishedAt,
            JsonNode result,
            String errorSummary) {
    }
}
