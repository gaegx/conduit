package com.diploma.platform.platformapi.pipeline;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class ApprovalRecipientRepository {

    private final JdbcTemplate jdbcTemplate;

    ApprovalRecipientRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    Optional<ApprovalRecipient> find(UUID executionId) {
        List<ApprovalRecipient> rows = jdbcTemplate.query(
                """
                SELECT u.email, u.mail_locale, c.name, v.version_number, c.id
                FROM pipeline_executions e
                JOIN connectors c ON c.id = e.connector_id
                JOIN connector_versions v ON v.id = e.version_id
                JOIN users u ON u.id = c.created_by
                WHERE e.id = ?
                  AND u.email IS NOT NULL
                  AND u.email_verified_at IS NOT NULL
                """,
                (rs, rowNum) -> new ApprovalRecipient(
                        rs.getString("email"),
                        rs.getString("mail_locale"),
                        rs.getString("name"),
                        rs.getInt("version_number"),
                        rs.getObject("id", UUID.class)),
                executionId);
        return rows.stream().findFirst();
    }
}
