CREATE TABLE email_verification_tokens (
    token        TEXT PRIMARY KEY,
    player_id    UUID NOT NULL REFERENCES players (id),
    expires_at   TIMESTAMPTZ NOT NULL,
    used_at      TIMESTAMPTZ NULL,
    created_at   TIMESTAMPTZ NOT NULL
);

CREATE INDEX idx_email_verification_tokens_player_id ON email_verification_tokens (player_id);
