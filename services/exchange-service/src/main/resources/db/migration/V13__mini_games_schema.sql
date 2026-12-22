-- Mini-games schema (roulette, upgrader, slots) settled against System Treasury account.

CREATE TABLE mini_game_rounds (
    id                           UUID PRIMARY KEY,
    player_id                    UUID NOT NULL REFERENCES players (id),
    game_type                    TEXT NOT NULL,
    stake_minor                  BIGINT NOT NULL,
    payout_minor                 BIGINT NOT NULL,
    net_minor                    BIGINT NOT NULL,
    won                          BOOLEAN NOT NULL,
    multiplier_bps               INT NOT NULL,
    selection                    TEXT NOT NULL,
    outcome_code                 TEXT NOT NULL,
    outcome_detail               TEXT NOT NULL,
    balance_after_minor          BIGINT NOT NULL,
    treasury_balance_after_minor BIGINT NOT NULL,
    idempotency_key              TEXT NULL,
    created_at                   TIMESTAMPTZ NOT NULL,
    CONSTRAINT chk_mini_game_type CHECK (game_type IN ('ROULETTE', 'UPGRADER', 'SLOTS')),
    CONSTRAINT chk_mini_game_stake_positive CHECK (stake_minor > 0),
    CONSTRAINT chk_mini_game_payout_non_negative CHECK (payout_minor >= 0),
    CONSTRAINT chk_mini_game_multiplier_non_negative CHECK (multiplier_bps >= 0),
    CONSTRAINT chk_mini_game_balance_non_negative CHECK (balance_after_minor >= 0),
    CONSTRAINT chk_mini_game_treasury_balance_non_negative CHECK (treasury_balance_after_minor >= 0)
);

CREATE INDEX idx_mini_game_rounds_player_created_at
    ON mini_game_rounds (player_id, created_at DESC);

CREATE INDEX idx_mini_game_rounds_player_type_created_at
    ON mini_game_rounds (player_id, game_type, created_at DESC);

CREATE UNIQUE INDEX uq_mini_game_rounds_player_idempotency
    ON mini_game_rounds (player_id, idempotency_key)
    WHERE idempotency_key IS NOT NULL;

-- One-shot marker guaranteeing System Treasury receives initial casino liquidity at most once.
CREATE TABLE mini_game_treasury_seed (
    id           SMALLINT PRIMARY KEY,
    seeded_minor BIGINT NOT NULL,
    seeded_at    TIMESTAMPTZ NOT NULL,
    CONSTRAINT chk_mini_game_treasury_seed_singleton CHECK (id = 1),
    CONSTRAINT chk_mini_game_treasury_seed_non_negative CHECK (seeded_minor >= 0)
);
