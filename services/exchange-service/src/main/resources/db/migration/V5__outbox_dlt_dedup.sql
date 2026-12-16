-- Phase 4: DLT hardening + consumer dedup.
ALTER TABLE outbox
    ADD COLUMN IF NOT EXISTS dlt_attempts INT NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS dlt_published_at TIMESTAMPTZ NULL;

CREATE TABLE IF NOT EXISTS processed_events (
    event_id UUID PRIMARY KEY,
    topic TEXT NOT NULL,
    partition INT,
    consumer_offset BIGINT,
    processed_at TIMESTAMPTZ NOT NULL
);
