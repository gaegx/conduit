package com.diploma.platform.platformapi.connector;

import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class ChatQuestionNotificationRepository {

    private final JdbcTemplate jdbc;

    ChatQuestionNotificationRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    boolean claim(UUID messageId) {
        int inserted = jdbc.update(
                """
                INSERT INTO connector_chat_notifications (message_id, status)
                VALUES (?, 'PENDING')
                ON CONFLICT (message_id) DO NOTHING
                """,
                messageId);
        if (inserted > 0) {
            return true;
        }
        List<String> statuses = jdbc.query(
                "SELECT status FROM connector_chat_notifications WHERE message_id = ?",
                (rs, rowNum) -> rs.getString("status"),
                messageId);
        if (statuses.isEmpty()) {
            return false;
        }
        String status = statuses.getFirst();
        if ("FAILED".equals(status)) {
            return jdbc.update(
                    """
                    UPDATE connector_chat_notifications
                    SET status = 'PENDING', attempted_at = now()
                    WHERE message_id = ? AND status = 'FAILED'
                    """,
                    messageId) > 0;
        }
        if ("PENDING".equals(status)) {
            return jdbc.update(
                    """
                    UPDATE connector_chat_notifications
                    SET attempted_at = now()
                    WHERE message_id = ?
                      AND status = 'PENDING'
                      AND attempted_at < now() - interval '2 minutes'
                    """,
                    messageId) > 0;
        }
        return false;
    }

    List<OpenChatQuestion> findRetryableOpenQuestions() {
        return jdbc.query(
                """
                SELECT m.id, m.connector_id, m.body
                FROM connector_chat_notifications n
                JOIN connector_chat_messages m ON m.id = n.message_id
                WHERE m.open = true
                  AND (
                    n.status = 'FAILED'
                    OR (n.status = 'PENDING' AND n.attempted_at < now() - interval '2 minutes')
                  )
                """,
                (rs, rowNum) -> new OpenChatQuestion(
                        rs.getObject("id", UUID.class),
                        rs.getObject("connector_id", UUID.class),
                        rs.getString("body")));
    }

    void markSent(UUID messageId) {
        jdbc.update(
                "UPDATE connector_chat_notifications SET status = 'SENT', sent_at = now() WHERE message_id = ?",
                messageId);
    }

    void markSkipped(UUID messageId) {
        jdbc.update("UPDATE connector_chat_notifications SET status = 'SKIPPED' WHERE message_id = ?", messageId);
    }

    void markFailed(UUID messageId) {
        jdbc.update("UPDATE connector_chat_notifications SET status = 'FAILED' WHERE message_id = ?", messageId);
    }
}
