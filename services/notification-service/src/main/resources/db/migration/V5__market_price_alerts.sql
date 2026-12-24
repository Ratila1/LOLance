-- V5__market_price_alerts.sql - market (fair) price tracking and cooldown for repeatable market alerts
CREATE TABLE last_market_prices (
    ticker VARCHAR(16) NOT NULL,
    price_minor BIGINT NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (ticker)
);

ALTER TABLE subscriptions ADD COLUMN last_triggered_at TIMESTAMPTZ;
