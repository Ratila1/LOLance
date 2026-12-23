CREATE TABLE refresh_tokens (
    token_hash TEXT PRIMARY KEY,
    player_id UUID NOT NULL REFERENCES players (id),
    expires_at TIMESTAMPTZ NOT NULL,
    revoked_at TIMESTAMPTZ NULL,
    created_at TIMESTAMPTZ NOT NULL
);

CREATE INDEX idx_refresh_tokens_player_id ON refresh_tokens (player_id);
CREATE INDEX idx_refresh_tokens_expires_at ON refresh_tokens (expires_at);
