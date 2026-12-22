-- Debezium does not update outbox.published_at, so retention cleanup deletes by created_at.
-- CONCURRENTLY cannot run inside a transaction block: this migration is executed with
-- executeInTransaction=false (see V12__outbox_cleanup_index.sql.conf), and
-- spring.flyway.postgresql.transactional-lock=false switches Flyway to session-level locks
-- so the index build does not block INSERTs on the hot outbox table.
-- Drop first so an INVALID index left by an interrupted concurrent build is not reused by IF NOT EXISTS.
DROP INDEX CONCURRENTLY IF EXISTS idx_outbox_created_at;

CREATE INDEX CONCURRENTLY idx_outbox_created_at ON outbox (created_at);
