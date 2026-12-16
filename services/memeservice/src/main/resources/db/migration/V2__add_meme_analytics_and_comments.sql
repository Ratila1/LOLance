ALTER TABLE memes
    ADD COLUMN views_count        BIGINT           NOT NULL DEFAULT 0,
    ADD COLUMN likes_count        BIGINT           NOT NULL DEFAULT 0,
    ADD COLUMN reposts_count      BIGINT           NOT NULL DEFAULT 0,
    ADD COLUMN comments_count     BIGINT           NOT NULL DEFAULT 0,
    ADD COLUMN forecast_score     DOUBLE PRECISION NOT NULL DEFAULT 10.0,
    ADD COLUMN forecast_direction VARCHAR(16)      NOT NULL DEFAULT 'STABLE';

CREATE TABLE meme_comments (
    id         BIGSERIAL    PRIMARY KEY,
    meme_id    UUID         NOT NULL REFERENCES memes (id) ON DELETE CASCADE,
    author     VARCHAR(64)  NOT NULL,
    text       TEXT         NOT NULL,
    created_at TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE INDEX idx_meme_comments_meme_created
    ON meme_comments (meme_id, created_at DESC);
