CREATE TABLE IF NOT EXISTS telemetry_events
(
    event_id String,
    type String,
    connector_id String,
    execution_id String,
    stage String,
    ts DateTime64(3, 'UTC'),
    payload String
)
ENGINE = MergeTree
ORDER BY (execution_id, stage, ts, event_id);
