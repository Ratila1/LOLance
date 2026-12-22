-- Phase 5: cumulative cost basis for positions; avg_price_minor becomes derived/compat.
-- Pre-existing rows backfilled approximately from the (truncated) stored average.
ALTER TABLE positions ADD COLUMN cost_minor BIGINT NOT NULL DEFAULT 0;

UPDATE positions SET cost_minor = avg_price_minor * quantity;
