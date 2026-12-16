-- Phase 6: claim-order index for the outbox relay; supersedes V3's idx_outbox_pending.
-- DEVIATION from plan: plain CREATE INDEX in a transactional migration, not CONCURRENTLY.
-- CREATE INDEX CONCURRENTLY was attempted twice (Phase 6 agent, then parent integration):
-- both times Flyway failed with 55P03 lock timeout because the PostgreSQL transactional
-- advisory lock could not be disabled via Boot configuration in this stack
-- (spring.flyway.properties.flyway.postgresql.transactional.lock=false had no effect;
-- no discoverable Boot 4 property for PostgreSQLConfigurationExtension). At this
-- service's scale the plain index build lock is acceptable; revisit CONCURRENTLY
-- with a programmatically configured FluentConfiguration (transactionalLock=false)
-- in a dedicated migration job.
SET LOCAL lock_timeout = '5s';

DROP INDEX IF EXISTS idx_outbox_claim_order;
DROP INDEX IF EXISTS idx_outbox_pending;

CREATE INDEX idx_outbox_claim_order
    ON outbox (available_at, created_at, id)
    WHERE published_at IS NULL AND dead_at IS NULL;
