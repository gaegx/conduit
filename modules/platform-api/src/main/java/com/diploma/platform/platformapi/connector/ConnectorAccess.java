package com.diploma.platform.platformapi.connector;

import java.util.UUID;

import com.diploma.platform.platformapi.auth.CurrentUser;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
public class ConnectorAccess {

    private final JdbcTemplate jdbcTemplate;
    private final CurrentUser currentUser;

    ConnectorAccess(JdbcTemplate jdbcTemplate, CurrentUser currentUser) {
        this.jdbcTemplate = jdbcTemplate;
        this.currentUser = currentUser;
    }

    public UUID requireUserId() {
        return currentUser.requireUserId();
    }

    public void requireOwned(UUID connectorId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM connectors WHERE id = ? AND created_by = ?",
                Integer.class,
                connectorId,
                currentUser.requireUserId());
        if (count == null || count == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Connector not found");
        }
    }

    public void requireOwnedExecution(UUID executionId) {
        Integer count = jdbcTemplate.queryForObject(
                """
                        SELECT COUNT(*)
                        FROM pipeline_executions e
                        JOIN connectors c ON c.id = e.connector_id
                        WHERE e.id = ? AND c.created_by = ?
                        """,
                Integer.class,
                executionId,
                currentUser.requireUserId());
        if (count == null || count == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Pipeline execution not found");
        }
    }
}
