-- Debezium does not update outbox.published_at, so retention cleanup deletes by created_at.
-- Plain CREATE INDEX in a transactional migration, matching V7 (CONCURRENTLY + Flyway's
-- PostgreSQL advisory lock causes lock_timeout failures in this stack at this table size).
SET LOCAL lock_timeout = '5s';

CREATE INDEX IF NOT EXISTS idx_outbox_created_at ON outbox (created_at);
