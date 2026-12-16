-- Exchange service schema (source of truth for players/accounts/trading)

CREATE TABLE players (
    id              UUID PRIMARY KEY,
    display_name    TEXT NOT NULL,
    kind            TEXT NOT NULL,
    status          TEXT NOT NULL DEFAULT 'ACTIVE',
    avatar_url      TEXT NULL,
    bio             TEXT NULL,
    created_at      TIMESTAMPTZ NOT NULL,
    updated_at      TIMESTAMPTZ NOT NULL,
    CONSTRAINT chk_players_kind CHECK (kind IN ('HUMAN', 'BOT', 'MARKET_MAKER', 'SYSTEM')),
    CONSTRAINT chk_players_status CHECK (status IN ('ACTIVE', 'BLOCKED'))
);

CREATE TABLE player_credentials (
    player_id           UUID PRIMARY KEY REFERENCES players (id),
    email               TEXT NOT NULL,
    password_hash       TEXT NOT NULL,
    email_verified_at   TIMESTAMPTZ NULL,
    password_changed_at TIMESTAMPTZ NULL,
    last_login_at       TIMESTAMPTZ NULL,
    failed_login_count  INT NOT NULL DEFAULT 0,
    CONSTRAINT uq_player_credentials_email UNIQUE (email),
    CONSTRAINT chk_player_credentials_failed_login_count CHECK (failed_login_count >= 0)
);

CREATE TABLE api_keys (
    key_hash      TEXT PRIMARY KEY,
    key_prefix    TEXT NOT NULL,
    player_id     UUID NOT NULL REFERENCES players (id),
    name          TEXT NULL,
    created_at    TIMESTAMPTZ NOT NULL,
    last_used_at  TIMESTAMPTZ NULL,
    revoked       BOOLEAN NOT NULL DEFAULT FALSE
);

CREATE INDEX idx_api_keys_player_id ON api_keys (player_id);
CREATE INDEX idx_api_keys_player_active ON api_keys (player_id) WHERE revoked = FALSE;

CREATE TABLE accounts (
    player_id       UUID PRIMARY KEY REFERENCES players (id),
    balance_minor   BIGINT NOT NULL,
    reserved_minor  BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT chk_accounts_balance_non_negative CHECK (balance_minor >= 0),
    CONSTRAINT chk_accounts_reserved_non_negative CHECK (reserved_minor >= 0),
    CONSTRAINT chk_accounts_reserved_le_balance CHECK (reserved_minor <= balance_minor)
);

CREATE TABLE instruments (
    ticker            TEXT PRIMARY KEY,
    meme_id           UUID NOT NULL UNIQUE,
    status            TEXT NOT NULL,
    last_price_minor  BIGINT NOT NULL,
    total_shares      BIGINT NOT NULL,
    listed_at         TIMESTAMPTZ NOT NULL,
    CONSTRAINT chk_instruments_status CHECK (status IN ('TRADING', 'DELISTED')),
    CONSTRAINT chk_instruments_last_price_positive CHECK (last_price_minor >= 0),
    CONSTRAINT chk_instruments_total_shares_positive CHECK (total_shares > 0)
);

CREATE TABLE positions (
    player_id          UUID NOT NULL REFERENCES players (id),
    ticker             TEXT NOT NULL REFERENCES instruments (ticker),
    quantity           BIGINT NOT NULL DEFAULT 0,
    reserved_quantity  BIGINT NOT NULL DEFAULT 0,
    avg_price_minor    BIGINT NOT NULL DEFAULT 0,
    PRIMARY KEY (player_id, ticker),
    CONSTRAINT chk_positions_quantity_non_negative CHECK (quantity >= 0),
    CONSTRAINT chk_positions_reserved_non_negative CHECK (reserved_quantity >= 0),
    CONSTRAINT chk_positions_reserved_le_quantity CHECK (reserved_quantity <= quantity),
    CONSTRAINT chk_positions_avg_price_non_negative CHECK (avg_price_minor >= 0)
);

CREATE INDEX idx_positions_ticker ON positions (ticker);

CREATE TABLE orders (
    id               UUID PRIMARY KEY,
    player_id        UUID NOT NULL REFERENCES players (id),
    ticker           TEXT NOT NULL REFERENCES instruments (ticker),
    side             TEXT NOT NULL,
    type             TEXT NOT NULL,
    quantity         BIGINT NOT NULL,
    price_minor      BIGINT NULL,
    filled_quantity  BIGINT NOT NULL DEFAULT 0,
    status           TEXT NOT NULL,
    seq              BIGINT NOT NULL,
    created_at       TIMESTAMPTZ NOT NULL,
    updated_at       TIMESTAMPTZ NOT NULL,
    CONSTRAINT chk_orders_side CHECK (side IN ('BUY', 'SELL')),
    CONSTRAINT chk_orders_type CHECK (type IN ('LIMIT', 'MARKET')),
    CONSTRAINT chk_orders_status CHECK (status IN ('OPEN', 'PARTIALLY_FILLED', 'FILLED', 'CANCELLED', 'REJECTED')),
    CONSTRAINT chk_orders_quantity_positive CHECK (quantity > 0),
    CONSTRAINT chk_orders_filled_non_negative CHECK (filled_quantity >= 0),
    CONSTRAINT chk_orders_filled_le_quantity CHECK (filled_quantity <= quantity),
    CONSTRAINT chk_orders_price_positive CHECK (price_minor IS NULL OR price_minor > 0),
    CONSTRAINT chk_orders_limit_price_required CHECK ((type = 'LIMIT' AND price_minor IS NOT NULL) OR (type = 'MARKET' AND price_minor IS NULL)),
    CONSTRAINT chk_orders_seq_positive CHECK (seq > 0)
);

CREATE INDEX idx_orders_player_status_created_at ON orders (player_id, status, created_at DESC);
CREATE INDEX idx_orders_player_ticker_created_at ON orders (player_id, ticker, created_at DESC);
CREATE INDEX idx_orders_ticker_status_seq ON orders (ticker, status, seq);

CREATE TABLE trades (
    id             UUID PRIMARY KEY,
    ticker         TEXT NOT NULL REFERENCES instruments (ticker),
    sequence       BIGINT NOT NULL,
    price_minor    BIGINT NOT NULL,
    quantity       BIGINT NOT NULL,
    buyer_id       UUID NOT NULL REFERENCES players (id),
    seller_id      UUID NOT NULL REFERENCES players (id),
    buy_order_id   UUID NULL REFERENCES orders (id),
    sell_order_id  UUID NULL REFERENCES orders (id),
    kind           TEXT NOT NULL,
    executed_at    TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_trades_ticker_sequence UNIQUE (ticker, sequence),
    CONSTRAINT chk_trades_sequence_positive CHECK (sequence > 0),
    CONSTRAINT chk_trades_price_positive CHECK (price_minor > 0),
    CONSTRAINT chk_trades_quantity_positive CHECK (quantity > 0),
    CONSTRAINT chk_trades_kind CHECK (kind IN ('MATCH', 'DELISTING_SETTLEMENT'))
);

CREATE INDEX idx_trades_ticker_executed_at ON trades (ticker, executed_at DESC);
CREATE INDEX idx_trades_buyer_id ON trades (buyer_id);
CREATE INDEX idx_trades_seller_id ON trades (seller_id);

CREATE TABLE idempotency_keys (
    player_id     UUID NOT NULL REFERENCES players (id),
    key           TEXT NOT NULL,
    request_hash  TEXT NOT NULL,
    order_id      UUID NOT NULL REFERENCES orders (id),
    created_at    TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (player_id, key)
);

CREATE INDEX idx_idempotency_keys_order_id ON idempotency_keys (order_id);

CREATE TABLE outbox (
    id             UUID PRIMARY KEY,
    topic          TEXT NOT NULL,
    key            TEXT NOT NULL,
    event_type     TEXT NOT NULL,
    payload        JSONB NOT NULL,
    trace_context  TEXT NULL,
    created_at     TIMESTAMPTZ NOT NULL,
    published_at   TIMESTAMPTZ NULL
);

CREATE INDEX idx_outbox_unpublished ON outbox (created_at) WHERE published_at IS NULL;
CREATE INDEX idx_outbox_topic_created_at ON outbox (topic, created_at);
