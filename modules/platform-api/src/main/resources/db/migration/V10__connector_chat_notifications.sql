CREATE TABLE connector_chat_notifications (
  message_id UUID PRIMARY KEY REFERENCES connector_chat_messages(id) ON DELETE CASCADE,
  status VARCHAR(16) NOT NULL,
  attempted_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  sent_at TIMESTAMPTZ
);
