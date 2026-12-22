package com.diploma.platform.platformapi.connector;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class ChatQuestionRecipientRepository {

    private final JdbcTemplate jdbc;

    ChatQuestionRecipientRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    Optional<ChatQuestionRecipient> find(UUID connectorId) {
        List<ChatQuestionRecipient> rows = jdbc.query(
                """
                SELECT u.email, u.mail_locale, c.name, c.id
                FROM connectors c
                JOIN users u ON u.id = c.created_by
                WHERE c.id = ?
                  AND u.email IS NOT NULL
                  AND u.email_verified_at IS NOT NULL
                """,
                (rs, rowNum) -> new ChatQuestionRecipient(
                        rs.getString("email"),
                        rs.getString("mail_locale"),
                        rs.getString("name"),
                        rs.getObject("id", UUID.class)),
                connectorId);
        return rows.stream().findFirst();
    }
}
