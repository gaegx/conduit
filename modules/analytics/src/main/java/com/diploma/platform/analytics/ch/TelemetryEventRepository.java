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

    public List<com.diploma.platform.analytics.records.CollectedRecord> findCollected(String connectorId, java.time.Instant from) {
        return jdbcTemplate.query(
                """
                        SELECT connector_id, execution_id, stage, ts, payload
                        FROM telemetry_events
                        WHERE type = 'telemetry.event'
                          AND connector_id = ?
                          AND ts >= ?
                        ORDER BY ts ASC, event_id ASC
                        LIMIT 20000
                        """,
                (rs, rowNum) -> toCollected(
                        rs.getTimestamp("ts").toInstant(),
                        rs.getString("connector_id"),
                        rs.getString("execution_id"),
                        rs.getString("stage"),
                        rs.getString("payload")),
                connectorId,
                java.sql.Timestamp.from(from));
    }

    public List<String> connectorIdsWithEventsSince(java.time.Instant from) {
        return jdbcTemplate.query(
                """
                        SELECT DISTINCT connector_id
                        FROM telemetry_events
                        WHERE type = 'telemetry.event'
                          AND ts >= ?
                        """,
                (rs, rowNum) -> rs.getString("connector_id"),
                java.sql.Timestamp.from(from));
    }

    private static com.diploma.platform.analytics.records.CollectedRecord toCollected(
            java.time.Instant ts, String connectorId, String executionId, String stage, String payloadJson) {
        String eventType = "";
        String topic = "";
        String payload = payloadJson == null ? "" : payloadJson;
        try {
            com.fasterxml.jackson.databind.JsonNode node = new com.fasterxml.jackson.databind.ObjectMapper().readTree(payloadJson);
            eventType = node.path("eventType").asText("");
            topic = node.path("topic").asText("");
            if (node.has("payload")) {
                payload = node.get("payload").toString();
            }
        } catch (Exception ignored) {
            // keep raw payload when the stored envelope is not JSON
        }
        return new com.diploma.platform.analytics.records.CollectedRecord(
                ts, connectorId, executionId, stage, eventType, topic, payload);
    }
}
