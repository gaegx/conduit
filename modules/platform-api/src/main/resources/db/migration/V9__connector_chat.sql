CREATE TABLE connector_chat_messages (
  id UUID PRIMARY KEY,
  connector_id UUID NOT NULL REFERENCES connectors(id) ON DELETE CASCADE,
  role VARCHAR(16) NOT NULL,
  body TEXT NOT NULL,
  question_id VARCHAR(64),
  param_name VARCHAR(128),
  choices_json JSONB,
  open BOOLEAN NOT NULL DEFAULT false,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX connector_chat_messages_connector_created
  ON connector_chat_messages (connector_id, created_at, id);
