package com.diploma.platform.platformapi.secret;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class SecretRepository {

    private final JdbcTemplate jdbcTemplate;

    SecretRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    boolean connectorExists(UUID connectorId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM connectors WHERE id = ?",
                Integer.class,
                connectorId);
        return count != null && count > 0;
    }

    List<String> findRefs(UUID connectorId) {
        return jdbcTemplate.query(
                "SELECT secret_ref FROM connector_secrets WHERE connector_id = ? ORDER BY secret_ref",
                (rs, rowNum) -> rs.getString("secret_ref"),
                connectorId);
    }

    Map<String, String> findEncryptedValues(UUID connectorId) {
        Map<String, String> values = new LinkedHashMap<>();
        jdbcTemplate.query(
                "SELECT secret_ref, secret_value FROM connector_secrets WHERE connector_id = ? ORDER BY secret_ref",
                rs -> {
                    values.put(rs.getString("secret_ref"), rs.getString("secret_value"));
                },
                connectorId);
        return values;
    }

    void upsert(UUID connectorId, String secretRef, String encryptedValue) {
        jdbcTemplate.update(
                """
                INSERT INTO connector_secrets (connector_id, secret_ref, secret_value, updated_at)
                VALUES (?, ?, ?, now())
                ON CONFLICT (connector_id, secret_ref)
                DO UPDATE SET secret_value = EXCLUDED.secret_value, updated_at = now()
                """,
                connectorId,
                secretRef,
                encryptedValue);
    }
}
