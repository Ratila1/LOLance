-- V4__audit_hardening.sql - align ticker length (16), track digest_day/sent_at/in_dlq, index stale recovery
ALTER TABLE subscriptions ALTER COLUMN ticker SET DATA TYPE VARCHAR(16);
ALTER TABLE last_prices ALTER COLUMN ticker SET DATA TYPE VARCHAR(16);

ALTER TABLE sent_notifications ADD COLUMN digest_day VARCHAR(10);
ALTER TABLE sent_notifications ADD COLUMN sent_at TIMESTAMPTZ;
ALTER TABLE sent_notifications ADD COLUMN in_dlq BOOLEAN NOT NULL DEFAULT false;

CREATE INDEX idx_sent_notifications_stale_recovery
    ON sent_notifications(updated_at)
    WHERE status IN ('SENDING', 'PENDING');
