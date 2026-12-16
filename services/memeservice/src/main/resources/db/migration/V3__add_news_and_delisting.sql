ALTER TABLE memes
    ADD COLUMN delisted_at   TIMESTAMPTZ,
    ADD COLUMN delist_reason VARCHAR(32);

CREATE INDEX idx_memes_external_id
    ON memes (external_id)
    WHERE external_id IS NOT NULL;

CREATE TABLE news_items (
    news_id          UUID         PRIMARY KEY,
    external_meme_id VARCHAR(255),
    meme_id          UUID         REFERENCES memes (id) ON DELETE SET NULL,
    ticker           VARCHAR(16),
    news_type        VARCHAR(32)  NOT NULL,
    headline         TEXT         NOT NULL,
    description      TEXT,
    published_at     TIMESTAMPTZ  NOT NULL,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE INDEX idx_news_items_published_at
    ON news_items (published_at DESC);

CREATE INDEX idx_news_items_ticker_published_at
    ON news_items (ticker, published_at DESC)
    WHERE ticker IS NOT NULL;
