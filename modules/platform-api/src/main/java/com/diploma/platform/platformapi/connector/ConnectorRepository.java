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

    ConnectorRow create(String name, JsonNode manifest) {
        UUID connectorId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();

        jdbcTemplate.update(
                "INSERT INTO connectors (id, name) VALUES (?, ?)",
                connectorId, name);
        jdbcTemplate.update(
                """
                        INSERT INTO connector_versions
                            (id, connector_id, version_number, manifest_json, status, immutable)
                        VALUES (?, ?, 1, ?::jsonb, 'CREATED', true)
                        """,
                versionId, connectorId, manifest.toString());

        return findById(connectorId).orElseThrow();
    }

    List<ConnectorRow> findAll() {
        return jdbcTemplate.query(
                """
                        SELECT c.id, c.name, v.version_number, v.manifest_json::text AS manifest_json, v.status
                        FROM connectors c
                        JOIN connector_versions v ON v.connector_id = c.id
                        WHERE v.version_number = (
                            SELECT max(v2.version_number)
                            FROM connector_versions v2
                            WHERE v2.connector_id = c.id
                        )
                        ORDER BY c.created_at, c.id
                        """,
                this::mapRow);
    }

    Optional<ConnectorRow> findById(UUID id) {
        List<ConnectorRow> rows = jdbcTemplate.query(
                """
                        SELECT c.id, c.name, v.version_number, v.manifest_json::text AS manifest_json, v.status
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

    private ConnectorRow mapRow(ResultSet rs, int rowNum) throws SQLException {
        try {
            return new ConnectorRow(
                    UUID.fromString(rs.getString("id")),
                    rs.getString("name"),
                    rs.getInt("version_number"),
                    objectMapper.readTree(rs.getString("manifest_json")),
                    rs.getString("status"));
        } catch (Exception ex) {
            throw new SQLException("Failed to read connector manifest", ex);
        }
    }

    record ConnectorRow(UUID id, String name, int versionNumber, JsonNode manifest, String status) {
    }
}
