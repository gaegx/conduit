package com.diploma.platform.platformapi.connector;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class ConnectorChatRepository {

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    ConnectorChatRepository(JdbcTemplate jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    List<ChatMessage> list(UUID connectorId) {
        return jdbc.query(
                """
                SELECT id, role, body, question_id, param_name, choices_json::text, open, created_at, seq
                FROM connector_chat_messages
                WHERE connector_id = ?
                ORDER BY seq
                """,
                this::map,
                connectorId);
    }

    Optional<ChatMessage> openQuestion(UUID connectorId) {
        List<ChatMessage> rows = jdbc.query(
                """
                SELECT id, role, body, question_id, param_name, choices_json::text, open, created_at, seq
                FROM connector_chat_messages
                WHERE connector_id = ? AND open = true
                ORDER BY seq DESC
                LIMIT 1
                """,
                this::map,
                connectorId);
        return rows.stream().findFirst();
    }

    UUID insert(UUID connectorId, String role, String body, String questionId, String paramName, List<String> choices, boolean open) {
        UUID id = UUID.randomUUID();
        try {
            jdbc.update(
                    """
                    INSERT INTO connector_chat_messages
                        (id, connector_id, role, body, question_id, param_name, choices_json, open)
                    VALUES (?, ?, ?, ?, ?, ?, ?::jsonb, ?)
                    """,
                    id,
                    connectorId,
                    role,
                    body,
                    questionId,
                    paramName,
                    choices == null ? null : mapper.writeValueAsString(choices),
                    open);
            return id;
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to store chat message", ex);
        }
    }

    void closeOpen(UUID connectorId) {
        jdbc.update("UPDATE connector_chat_messages SET open = false WHERE connector_id = ? AND open = true", connectorId);
    }

    Optional<ChatMessage> lastUserAnswer(UUID connectorId) {
        List<ChatMessage> rows = jdbc.query(
                """
                SELECT id, role, body, question_id, param_name, choices_json::text, open, created_at, seq
                FROM connector_chat_messages
                WHERE connector_id = ? AND role = 'user' AND question_id IS NOT NULL
                ORDER BY seq DESC
                LIMIT 1
                """,
                this::map,
                connectorId);
        return rows.stream().findFirst();
    }

    void deleteAnswerAndAfter(UUID connectorId, long seq) {
        jdbc.update(
                "DELETE FROM connector_chat_messages WHERE connector_id = ? AND seq >= ?",
                connectorId,
                seq);
    }

    Optional<ChatMessage> lastSystemQuestion(UUID connectorId, String questionId) {
        List<ChatMessage> rows = jdbc.query(
                """
                SELECT id, role, body, question_id, param_name, choices_json::text, open, created_at, seq
                FROM connector_chat_messages
                WHERE connector_id = ? AND role = 'system' AND question_id = ?
                ORDER BY seq DESC
                LIMIT 1
                """,
                this::map,
                connectorId,
                questionId);
        return rows.stream().findFirst();
    }

    boolean hasUserAnswerAfter(UUID connectorId, long seq) {
        Integer count = jdbc.queryForObject(
                """
                SELECT count(*) FROM connector_chat_messages
                WHERE connector_id = ? AND role = 'user' AND seq > ?
                """,
                Integer.class,
                connectorId,
                seq);
        return count != null && count > 0;
    }

    void reopen(UUID messageId) {
        jdbc.update("UPDATE connector_chat_messages SET open = true WHERE id = ?", messageId);
    }

    List<String> secretRefs(UUID connectorId) {
        return jdbc.query(
                "SELECT secret_ref FROM connector_secrets WHERE connector_id = ? ORDER BY secret_ref",
                (rs, rowNum) -> rs.getString(1),
                connectorId);
    }

    private ChatMessage map(ResultSet rs, int rowNum) throws SQLException {
        try {
            String choices = rs.getString("choices_json");
            List<String> parsed = choices == null || choices.isBlank()
                    ? List.of()
                    : mapper.readValue(choices, new TypeReference<List<String>>() { });
            return new ChatMessage(
                    rs.getObject("id", UUID.class),
                    rs.getString("role"),
                    rs.getString("body"),
                    rs.getString("question_id"),
                    rs.getString("param_name"),
                    parsed,
                    rs.getBoolean("open"),
                    rs.getObject("created_at", OffsetDateTime.class),
                    rs.getLong("seq"));
        } catch (Exception ex) {
            throw new SQLException("Failed to read chat message", ex);
        }
    }

    record ChatMessage(
            UUID id,
            String role,
            String text,
            String questionId,
            String paramName,
            List<String> choices,
            boolean open,
            OffsetDateTime createdAt,
            long seq) {
    }
}
