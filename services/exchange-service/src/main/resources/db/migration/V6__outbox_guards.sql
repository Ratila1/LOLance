-- Phase 6: outbox state guards + singleton MM/SYSTEM players.
SET LOCAL lock_timeout = '5s';

-- Pre-fix for any legacy rows written before the Phase 4 guards existed (published wins):
-- a row cannot be both published and dead. No-op on clean data.
UPDATE outbox SET dead_at = NULL
WHERE published_at IS NOT NULL AND dead_at IS NOT NULL;

ALTER TABLE outbox
    ADD CONSTRAINT chk_outbox_attempts_non_negative CHECK (attempts >= 0);

ALTER TABLE outbox
    ADD CONSTRAINT chk_outbox_published_dead_exclusive
    CHECK (NOT (published_at IS NOT NULL AND dead_at IS NOT NULL));

-- Exactly one MARKET_MAKER and one SYSTEM player ever (bootstrap race, Phase 6).
-- Plain CREATE UNIQUE INDEX inside this transactional migration is acceptable here:
-- players is a small internal table, unlike the hot outbox claim index in V7 which
-- uses CONCURRENTLY in its own non-transactional migration.
CREATE UNIQUE INDEX idx_players_singleton_kind
    ON players (kind) WHERE kind IN ('MARKET_MAKER', 'SYSTEM');
