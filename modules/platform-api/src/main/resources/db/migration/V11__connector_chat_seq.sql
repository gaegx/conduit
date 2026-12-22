ALTER TABLE connector_chat_messages
  ADD COLUMN seq BIGINT;

CREATE SEQUENCE connector_chat_messages_seq_seq;

UPDATE connector_chat_messages AS message
SET seq = ordered.n
FROM (
  SELECT id, row_number() OVER (ORDER BY created_at, id) AS n
  FROM connector_chat_messages
) AS ordered
WHERE message.id = ordered.id;

SELECT setval(
  'connector_chat_messages_seq_seq',
  COALESCE((SELECT MAX(seq) FROM connector_chat_messages), 1),
  (SELECT MAX(seq) IS NOT NULL FROM connector_chat_messages)
);

ALTER TABLE connector_chat_messages
  ALTER COLUMN seq SET DEFAULT nextval('connector_chat_messages_seq_seq'),
  ALTER COLUMN seq SET NOT NULL;

ALTER SEQUENCE connector_chat_messages_seq_seq OWNED BY connector_chat_messages.seq;
