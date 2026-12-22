CREATE TABLE tags (
    id   BIGSERIAL   PRIMARY KEY,
    name VARCHAR(64) NOT NULL UNIQUE
);

CREATE TABLE memes (
    id              UUID             PRIMARY KEY,
    ticker          VARCHAR(16)      NOT NULL UNIQUE,
    title           VARCHAR(255)     NOT NULL,
    description     TEXT,
    image_path      VARCHAR(512)     NOT NULL,
    content_type    VARCHAR(64)      NOT NULL,
    file_size_bytes BIGINT,
    phash           VARCHAR(64),
    source          VARCHAR(32)      NOT NULL,
    source_channel  VARCHAR(64),
    external_id     VARCHAR(255),
    virality_score  DOUBLE PRECISION NOT NULL DEFAULT 0,
    trend_phase     VARCHAR(32)      NOT NULL DEFAULT 'STABLE',
    status          VARCHAR(32)      NOT NULL DEFAULT 'ACTIVE',
    created_at      TIMESTAMPTZ      NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ      NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX uq_memes_source_external_id
    ON memes (source, source_channel, external_id)
    WHERE external_id IS NOT NULL;

CREATE INDEX idx_memes_phash
    ON memes (phash)
    WHERE phash IS NOT NULL;

CREATE INDEX idx_memes_status_virality
    ON memes (status, virality_score DESC);

CREATE TABLE meme_tags (
    meme_id UUID   NOT NULL REFERENCES memes (id) ON DELETE CASCADE,
    tag_id  BIGINT NOT NULL REFERENCES tags (id) ON DELETE CASCADE,
    PRIMARY KEY (meme_id, tag_id)
);

CREATE TABLE meme_virality_snapshots (
    id                  BIGSERIAL        PRIMARY KEY,
    meme_id             UUID             NOT NULL REFERENCES memes (id) ON DELETE CASCADE,
    virality_score      DOUBLE PRECISION NOT NULL,
    velocity            DOUBLE PRECISION NOT NULL,
    synthetic_views     BIGINT           NOT NULL DEFAULT 0,
    synthetic_reactions BIGINT           NOT NULL DEFAULT 0,
    phase               VARCHAR(32)      NOT NULL,
    recorded_at         TIMESTAMPTZ      NOT NULL DEFAULT now()
);

CREATE INDEX idx_snapshots_meme_recorded_at
    ON meme_virality_snapshots (meme_id, recorded_at DESC);

CREATE TABLE ingestion_checkpoints (
    source_key       VARCHAR(64) PRIMARY KEY,
    last_external_id VARCHAR(255),
    last_synced_at   TIMESTAMPTZ
);
