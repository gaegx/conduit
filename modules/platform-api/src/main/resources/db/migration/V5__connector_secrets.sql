CREATE TABLE connector_secrets (
  connector_id UUID NOT NULL REFERENCES connectors(id) ON DELETE CASCADE,
  secret_ref VARCHAR(128) NOT NULL,
  secret_value TEXT NOT NULL,
  updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  PRIMARY KEY (connector_id, secret_ref)
);
