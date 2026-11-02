CREATE TABLE pipeline_logs (
  id BIGSERIAL PRIMARY KEY,
  execution_id UUID NOT NULL REFERENCES pipeline_executions(id) ON DELETE CASCADE,
  connector_id UUID NOT NULL,
  stage VARCHAR(32),
  level VARCHAR(16) NOT NULL DEFAULT 'INFO',
  message TEXT NOT NULL,
  payload_json JSONB,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_pipeline_logs_execution_created
  ON pipeline_logs (execution_id, id);
