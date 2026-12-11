-- V1__init.sql - notification-service database schema

-- telegram_links: Telegram chat binding
CREATE TABLE telegram_links (
    player_id UUID NOT NULL,
    chat_id BIGINT NOT NULL UNIQUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (player_id)
);

-- link_codes: One-time codes for /start <code> binding flow
CREATE TABLE link_codes (
    code VARCHAR(8) NOT NULL,
    player_id UUID NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (code)
);

-- subscriptions: User subscriptions to notifications
CREATE TABLE subscriptions (
    id UUID NOT NULL,
    player_id UUID NOT NULL,
    type VARCHAR(30) NOT NULL,
    ticker VARCHAR(8),
    threshold_minor BIGINT,
    one_shot BOOLEAN NOT NULL DEFAULT false,
    active BOOLEAN NOT NULL DEFAULT true,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (id)
);

CREATE INDEX idx_subscriptions_player_active ON subscriptions(player_id, active);
CREATE INDEX idx_subscriptions_active_type_ticker ON subscriptions(active, type, ticker);
CREATE UNIQUE INDEX uq_subscriptions_active_digest ON subscriptions(player_id) WHERE type = 'DAILY_DIGEST' AND active = true;

-- sent_notifications: Dispatch state machine
CREATE TABLE sent_notifications (
    notification_id VARCHAR(64) NOT NULL,
    subscription_id UUID NOT NULL,
    player_id UUID NOT NULL,
    chat_id BIGINT NOT NULL,
    kind VARCHAR(30) NOT NULL,
    text TEXT,
    status VARCHAR(30) NOT NULL,
    attempt INT NOT NULL DEFAULT 0,
    telegram_message_id BIGINT,
    error TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (notification_id)
);

-- notification_log: Kafka deduplication log (subscription_id + event_id)
CREATE TABLE notification_log (
    subscription_id UUID NOT NULL,
    event_id UUID NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (subscription_id, event_id)
);

-- last_prices: Last trade price per ticker (for crossing detection)
CREATE TABLE last_prices (
    ticker VARCHAR(8) NOT NULL,
    price_minor BIGINT NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (ticker)
);

-- daily_stats: Aggregated trading stats per ticker per day (in digest zone)
CREATE TABLE daily_stats (
    ticker VARCHAR(8) NOT NULL,
    "day" DATE NOT NULL,
    volume_minor BIGINT NOT NULL DEFAULT 0,
    trades_count BIGINT NOT NULL DEFAULT 0,
    open_minor BIGINT,
    high_minor BIGINT,
    low_minor BIGINT,
    close_minor BIGINT,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (ticker, "day")
);

-- processed_trade_stats: Idempotency for daily_stats updates
CREATE TABLE processed_trade_stats (
    event_id UUID NOT NULL,
    processed_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (event_id)
);