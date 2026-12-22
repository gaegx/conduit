package com.diploma.platform.platformapi.connector;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class ConnectorRepository {

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    ConnectorRepository(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    /**
     * Creates connector + v1 and returns allocated ids before artifact URI is known.
     */
    AllocatedVersion allocateCreate(
            String name,
            UUID ownerId,
            JsonNode manifest,
            String manifestYaml,
            String contentDigest,
            String packageKind,
            JsonNode researchInput,
            String researchStatus) {
        UUID connectorId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO connectors (id, name, created_by) VALUES (?, ?, ?)",
                connectorId, name, ownerId);
        insertVersion(
                versionId,
                connectorId,
                1,
                manifest,
                manifestYaml,
                contentDigest,
                "pending://",
                packageKind,
                researchInput,
                researchStatus);
        return new AllocatedVersion(connectorId, versionId, 1);
    }

    AllocatedVersion allocateVersion(
            UUID connectorId,
            JsonNode manifest,
            String manifestYaml,
            String contentDigest,
            String packageKind) {
        Integer next = jdbcTemplate.queryForObject(
                "SELECT COALESCE(MAX(version_number), 0) + 1 FROM connector_versions WHERE connector_id = ?",
                Integer.class,
                connectorId);
        int versionNumber = next == null ? 1 : next;
        UUID versionId = UUID.randomUUID();
        insertVersion(
                versionId,
                connectorId,
                versionNumber,
                manifest,
                manifestYaml,
                contentDigest,
                "pending://",
                packageKind,
                null,
                "SUCCESS");
        return new AllocatedVersion(connectorId, versionId, versionNumber);
    }

    void updateResearchInput(UUID versionId, JsonNode researchInput) {
        jdbcTemplate.update(
                "UPDATE connector_versions SET research_input_json = ?::jsonb WHERE id = ?",
                researchInput == null ? null : researchInput.toString(),
                versionId);
    }

    Optional<JsonNode> findResearchInput(UUID versionId) {
        List<String> rows = jdbcTemplate.query(
                "SELECT research_input_json::text FROM connector_versions WHERE id = ?",
                (rs, rowNum) -> rs.getString(1),
                versionId);
        if (rows.isEmpty() || rows.getFirst() == null || rows.getFirst().isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(objectMapper.readTree(rows.getFirst()));
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to read research input", ex);
        }
    }

    AllocatedVersion allocateManualVersion(
            UUID connectorId,
            JsonNode manifest,
            String manifestYaml,
            String contentDigest,
            JsonNode researchInput) {
        Integer next = jdbcTemplate.queryForObject(
                "SELECT COALESCE(MAX(version_number), 0) + 1 FROM connector_versions WHERE connector_id = ?",
                Integer.class,
                connectorId);
        int versionNumber = next == null ? 1 : next;
        UUID versionId = UUID.randomUUID();
        insertVersion(
                versionId,
                connectorId,
                versionNumber,
                manifest,
                manifestYaml,
                contentDigest,
                "pending://",
                "MANIFEST",
                researchInput,
                "SUCCESS");
        return new AllocatedVersion(connectorId, versionId, versionNumber);
    }

    void updateArtifactUri(UUID versionId, String artifactUri) {
        jdbcTemplate.update(
                "UPDATE connector_versions SET artifact_uri = ? WHERE id = ?",
                artifactUri, versionId);
    }

    void replaceVersionManifest(
            UUID versionId,
            JsonNode manifest,
            String manifestYaml,
            String contentDigest,
            String artifactUri,
            String packageKind) {
        jdbcTemplate.update(
                """
                        UPDATE connector_versions
                        SET manifest_json = ?::jsonb,
                            manifest_yaml = ?,
                            content_digest = ?,
                            artifact_uri = ?,
                            package_kind = ?
                        WHERE id = ?
                        """,
                manifest.toString(),
                manifestYaml,
                contentDigest,
                artifactUri,
                packageKind,
                versionId);
    }

    List<VersionSummary> findVersions(UUID connectorId) {
        return jdbcTemplate.query(
                """
                        SELECT id, version_number, content_digest, artifact_uri, package_kind, status, research_status
                        FROM connector_versions
                        WHERE connector_id = ?
                        ORDER BY version_number DESC
                        """,
                (rs, rowNum) -> new VersionSummary(
                        UUID.fromString(rs.getString("id")),
                        rs.getInt("version_number"),
                        rs.getString("content_digest"),
                        rs.getString("artifact_uri"),
                        rs.getString("package_kind"),
                        rs.getString("status"),
                        rs.getString("research_status")),
                connectorId);
    }

    Optional<VersionArtifact> findArtifact(UUID versionId) {
        List<VersionArtifact> rows = jdbcTemplate.query(
                """
                        SELECT id, connector_id, version_number, manifest_json::text AS manifest_json,
                               manifest_yaml, content_digest, artifact_uri, package_kind, status
                        FROM connector_versions
                        WHERE id = ?
                        """,
                this::mapArtifact,
                versionId);
        return rows.stream().findFirst();
    }

    void updatePackageKind(UUID versionId, String packageKind) {
        jdbcTemplate.update(
                "UPDATE connector_versions SET package_kind = ? WHERE id = ?",
                packageKind,
                versionId);
    }

    Optional<VersionArtifact> findLatestArtifact(UUID connectorId) {
        List<VersionArtifact> rows = jdbcTemplate.query(
                """
                        SELECT id, connector_id, version_number, manifest_json::text AS manifest_json,
                               manifest_yaml, content_digest, artifact_uri, package_kind, status
                        FROM connector_versions
                        WHERE connector_id = ?
                        ORDER BY version_number DESC
                        LIMIT 1
                        """,
                this::mapArtifact,
                connectorId);
        return rows.stream().findFirst();
    }

    List<ConnectorRow> findAll(UUID ownerId) {
        return jdbcTemplate.query(
                """
                        SELECT c.id, c.name, v.version_number, v.manifest_json::text AS manifest_json,
                               v.manifest_yaml, v.status,
                               v.content_digest, v.artifact_uri, v.package_kind
                        FROM connectors c
                        JOIN connector_versions v ON v.connector_id = c.id
                        WHERE c.created_by = ?
                          AND v.version_number = (
                            SELECT max(v2.version_number)
                            FROM connector_versions v2
                            WHERE v2.connector_id = c.id
                        )
                        ORDER BY c.created_at, c.id
                        """,
                this::mapRow,
                ownerId);
    }

    Optional<ConnectorRow> findById(UUID id) {
        List<ConnectorRow> rows = jdbcTemplate.query(
                """
                        SELECT c.id, c.name, v.version_number, v.manifest_json::text AS manifest_json,
                               v.manifest_yaml, v.status,
                               v.content_digest, v.artifact_uri, v.package_kind
                        FROM connectors c
                        JOIN connector_versions v ON v.connector_id = c.id
                        WHERE c.id = ?
                        ORDER BY v.version_number DESC
                        LIMIT 1
                        """,
                this::mapRow,
                id);
        return rows.stream().findFirst();
    }

    boolean exists(UUID connectorId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM connectors WHERE id = ?",
                Integer.class,
                connectorId);
        return count != null && count > 0;
    }

    private void insertVersion(
            UUID versionId,
            UUID connectorId,
            int versionNumber,
            JsonNode manifest,
            String manifestYaml,
            String contentDigest,
            String artifactUri,
            String packageKind,
            JsonNode researchInput,
            String researchStatus) {
        jdbcTemplate.update(
                """
                        INSERT INTO connector_versions
                            (id, connector_id, version_number, manifest_json, status, immutable,
                             content_digest, artifact_uri, package_kind, manifest_yaml,
                             research_input_json, research_status)
                        VALUES (?, ?, ?, ?::jsonb, 'CREATED', true, ?, ?, ?, ?, ?::jsonb, ?)
                        """,
                versionId,
                connectorId,
                versionNumber,
                manifest.toString(),
                contentDigest,
                artifactUri,
                packageKind,
                manifestYaml,
                researchInput == null || researchInput.isNull() ? null : researchInput.toString(),
                researchStatus);
    }

    private ConnectorRow mapRow(ResultSet rs, int rowNum) throws SQLException {
        try {
            return new ConnectorRow(
                    UUID.fromString(rs.getString("id")),
                    rs.getString("name"),
                    rs.getInt("version_number"),
                    objectMapper.readTree(rs.getString("manifest_json")),
                    rs.getString("manifest_yaml"),
                    rs.getString("status"),
                    rs.getString("content_digest"),
                    rs.getString("artifact_uri"),
                    rs.getString("package_kind"));
        } catch (Exception ex) {
            throw new SQLException("Failed to read connector manifest", ex);
        }
    }

    private VersionArtifact mapArtifact(ResultSet rs, int rowNum) throws SQLException {
        try {
            return new VersionArtifact(
                    UUID.fromString(rs.getString("id")),
                    UUID.fromString(rs.getString("connector_id")),
                    rs.getInt("version_number"),
                    objectMapper.readTree(rs.getString("manifest_json")),
                    rs.getString("manifest_yaml"),
                    rs.getString("content_digest"),
                    rs.getString("artifact_uri"),
                    rs.getString("package_kind"),
                    rs.getString("status"));
        } catch (Exception ex) {
            throw new SQLException("Failed to read connector artifact", ex);
        }
    }

    record ConnectorRow(
            UUID id,
            String name,
            int versionNumber,
            JsonNode manifest,
            String manifestYaml,
            String status,
            String contentDigest,
            String artifactUri,
            String packageKind) {
    }

    record VersionArtifact(
            UUID versionId,
            UUID connectorId,
            int versionNumber,
            JsonNode manifest,
            String manifestYaml,
            String contentDigest,
            String artifactUri,
            String packageKind,
            String status) {
    }

    record AllocatedVersion(UUID connectorId, UUID versionId, int versionNumber) {
    }

    record VersionSummary(
            UUID id,
            int versionNumber,
            String contentDigest,
            String artifactUri,
            String packageKind,
            String status,
            String researchStatus) {
    }
}
