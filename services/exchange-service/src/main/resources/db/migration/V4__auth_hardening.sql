-- Phase 2 auth hardening: login lockout + API key expiry.

ALTER TABLE player_credentials
    ADD COLUMN IF NOT EXISTS locked_until TIMESTAMPTZ NULL;

ALTER TABLE api_keys
    ADD COLUMN IF NOT EXISTS expires_at TIMESTAMPTZ NULL;

UPDATE api_keys
SET expires_at = created_at + INTERVAL '90 days'
WHERE expires_at IS NULL;
