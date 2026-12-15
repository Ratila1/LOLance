CREATE TABLE IF NOT EXISTS starter_memes (
    id              UUID             PRIMARY KEY,
    ticker          VARCHAR(16)      NOT NULL UNIQUE,
    title           VARCHAR(255)     NOT NULL,
    description     TEXT,
    tags            TEXT[]           NOT NULL DEFAULT '{}',
    content_type    VARCHAR(64)      NOT NULL DEFAULT 'image/webp',
    file_size_bytes BIGINT           NOT NULL,
    phash           VARCHAR(64),
    image_data      BYTEA            NOT NULL,
    source          VARCHAR(32)      NOT NULL DEFAULT 'PINTEREST',
    created_at      TIMESTAMPTZ      NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_starter_memes_phash
    ON starter_memes (phash)
    WHERE phash IS NOT NULL;
