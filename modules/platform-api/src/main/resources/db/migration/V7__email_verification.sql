ALTER TABLE users
  ADD COLUMN email VARCHAR(320),
  ADD COLUMN email_verified_at TIMESTAMPTZ,
  ADD COLUMN mail_locale VARCHAR(8);

CREATE UNIQUE INDEX users_email_unique ON users (email) WHERE email IS NOT NULL;

CREATE TABLE email_verification_tokens (
  id UUID PRIMARY KEY,
  user_id UUID NOT NULL REFERENCES users(id),
  token_hash CHAR(64) NOT NULL UNIQUE,
  expires_at TIMESTAMPTZ NOT NULL,
  consumed_at TIMESTAMPTZ,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE email_verification_sends (
  id UUID PRIMARY KEY,
  email VARCHAR(320) NOT NULL,
  sent_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX email_verification_sends_email_sent_at
  ON email_verification_sends (email, sent_at DESC);

CREATE TABLE approval_notifications (
  execution_id UUID PRIMARY KEY REFERENCES pipeline_executions(id),
  status VARCHAR(16) NOT NULL,
  attempted_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  sent_at TIMESTAMPTZ
);
