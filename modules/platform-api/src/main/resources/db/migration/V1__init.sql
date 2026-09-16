CREATE TABLE users (
  id UUID PRIMARY KEY,
  username VARCHAR(64) UNIQUE NOT NULL,
  password_hash VARCHAR(100) NOT NULL
);

CREATE TABLE connectors (
  id UUID PRIMARY KEY,
  name VARCHAR(128) NOT NULL,
  created_by UUID REFERENCES users(id),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE connector_versions (
  id UUID PRIMARY KEY,
  connector_id UUID NOT NULL REFERENCES connectors(id),
  version_number INT NOT NULL,
  manifest_json JSONB NOT NULL,
  status VARCHAR(32) NOT NULL,
  immutable BOOLEAN NOT NULL DEFAULT true,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  UNIQUE(connector_id, version_number)
);

CREATE TABLE pipeline_executions (
  id UUID PRIMARY KEY,
  connector_id UUID NOT NULL REFERENCES connectors(id),
  version_id UUID NOT NULL REFERENCES connector_versions(id),
  status VARCHAR(32) NOT NULL,
  current_stage VARCHAR(32),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  finished_at TIMESTAMPTZ
);

CREATE TABLE pipeline_stages (
  id UUID PRIMARY KEY,
  execution_id UUID NOT NULL REFERENCES pipeline_executions(id),
  name VARCHAR(32) NOT NULL,
  status VARCHAR(32) NOT NULL,
  started_at TIMESTAMPTZ,
  finished_at TIMESTAMPTZ,
  duration_ms BIGINT,
  error_summary TEXT,
  result_json JSONB,
  artifact_refs JSONB,
  log_ref TEXT,
  UNIQUE(execution_id, name)
);

CREATE TABLE deployments (
  id UUID PRIMARY KEY,
  connector_id UUID NOT NULL,
  version_id UUID NOT NULL,
  status VARCHAR(32) NOT NULL,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
