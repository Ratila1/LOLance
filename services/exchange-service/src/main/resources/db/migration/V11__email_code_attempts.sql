ALTER TABLE email_verification_tokens
  ADD COLUMN code_hash TEXT,
  ADD COLUMN attempts INTEGER NOT NULL DEFAULT 0,
  ADD COLUMN resend_after TIMESTAMPTZ;

CREATE INDEX idx_email_verification_codes_active
  ON email_verification_tokens (player_id)
  WHERE code_hash IS NOT NULL AND used_at IS NULL;