package com.diploma.platform.platformapi.pipeline;

import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
class ApprovalNotificationRepository {

    private final JdbcTemplate jdbcTemplate;

    ApprovalNotificationRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    boolean claim(UUID executionId) {
        int inserted = jdbcTemplate.update(
                """
                INSERT INTO approval_notifications (execution_id, status)
                VALUES (?, 'PENDING')
                ON CONFLICT (execution_id) DO NOTHING
                """,
                executionId);
        if (inserted > 0) {
            return true;
        }
        List<String> statuses = jdbcTemplate.query(
                "SELECT status FROM approval_notifications WHERE execution_id = ?",
                (rs, rowNum) -> rs.getString("status"),
                executionId);
        if (statuses.isEmpty()) {
            return false;
        }
        String status = statuses.getFirst();
        if ("FAILED".equals(status)) {
            return jdbcTemplate.update(
                    """
                    UPDATE approval_notifications
                    SET status = 'PENDING', attempted_at = now()
                    WHERE execution_id = ? AND status = 'FAILED'
                    """,
                    executionId) > 0;
        }
        if ("PENDING".equals(status)) {
            return jdbcTemplate.update(
                    """
                    UPDATE approval_notifications
                    SET attempted_at = now()
                    WHERE execution_id = ?
                      AND status = 'PENDING'
                      AND attempted_at < now() - interval '2 minutes'
                    """,
                    executionId) > 0;
        }
        return false;
    }

    List<UUID> findRetryableWaitingApprovals() {
        return jdbcTemplate.query(
                """
                SELECT n.execution_id
                FROM approval_notifications n
                JOIN pipeline_executions e ON e.id = n.execution_id
                WHERE e.status = 'WAITING_APPROVAL'
                  AND (
                    n.status = 'FAILED'
                    OR (n.status = 'PENDING' AND n.attempted_at < now() - interval '2 minutes')
                  )
                """,
                (rs, rowNum) -> rs.getObject("execution_id", UUID.class));
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    void markSent(UUID executionId) {
        jdbcTemplate.update(
                "UPDATE approval_notifications SET status = 'SENT', sent_at = now() WHERE execution_id = ?",
                executionId);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    void markSkipped(UUID executionId) {
        jdbcTemplate.update(
                "UPDATE approval_notifications SET status = 'SKIPPED' WHERE execution_id = ?",
                executionId);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    void markFailed(UUID executionId) {
        jdbcTemplate.update(
                "UPDATE approval_notifications SET status = 'FAILED' WHERE execution_id = ?",
                executionId);
    }
}
