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

-- Flattened metric projection for Grafana (LLM tokens, connector latency, …).
CREATE VIEW IF NOT EXISTS telemetry_metrics AS
SELECT
    event_id,
    type,
    connector_id,
    execution_id,
    stage,
    ts,
    JSONExtractString(payload, 'name') AS name,
    JSONExtractString(payload, 'kind') AS kind,
    JSONExtractFloat(payload, 'value') AS value,
    JSONExtractString(payload, 'source') AS source,
    JSONExtractFloat(payload, 'latencyMs') AS latency_ms,
    JSONExtractString(JSONExtractRaw(payload, 'tags'), 'model') AS model,
    JSONExtractString(JSONExtractRaw(payload, 'tags'), 'role') AS role,
    JSONExtractString(JSONExtractRaw(payload, 'tags'), 'status') AS http_status,
    toFloat64OrZero(JSONExtractString(JSONExtractRaw(payload, 'tags'), 'prompt_tokens')) AS prompt_tokens,
    toFloat64OrZero(JSONExtractString(JSONExtractRaw(payload, 'tags'), 'completion_tokens')) AS completion_tokens
FROM telemetry_events
WHERE type = 'telemetry.metric';
