package com.diploma.platform.analytics.ch;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;

import com.diploma.platform.events.EventEnvelope;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class TelemetryEventRepository {

    private final JdbcTemplate jdbcTemplate;

    public TelemetryEventRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public void insert(EventEnvelope envelope, String payloadJson) {
        jdbcTemplate.update("""
                        INSERT INTO telemetry_events
                        (event_id, type, connector_id, execution_id, stage, ts, payload)
                        VALUES (?, ?, ?, ?, ?, ?, ?)
                        """,
                envelope.eventId(),
                envelope.type().wireValue(),
                envelope.connectorId(),
                envelope.executionId(),
                envelope.stage().name(),
                Timestamp.from(envelope.ts()),
                payloadJson);
    }

    public List<TelemetryEventRow> find(String executionId, String stage) {
        List<Object> args = new ArrayList<>();
        StringBuilder sql = new StringBuilder("""
                SELECT event_id, type, connector_id, execution_id, stage, ts, payload
                FROM telemetry_events
                WHERE 1 = 1
                """);
        if (executionId != null && !executionId.isBlank()) {
            sql.append(" AND execution_id = ?");
            args.add(executionId);
        }
        if (stage != null && !stage.isBlank()) {
            sql.append(" AND stage = ?");
            args.add(stage);
        }
        sql.append(" ORDER BY ts ASC, event_id ASC");

        return jdbcTemplate.query(sql.toString(), (rs, rowNum) -> new TelemetryEventRow(
                rs.getString("event_id"),
                rs.getString("type"),
                rs.getString("connector_id"),
                rs.getString("execution_id"),
                rs.getString("stage"),
                rs.getTimestamp("ts").toInstant(),
                rs.getString("payload")), args.toArray());
    }
}
