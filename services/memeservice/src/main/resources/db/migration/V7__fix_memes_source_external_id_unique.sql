DROP INDEX IF EXISTS uq_memes_source_external_id;

CREATE UNIQUE INDEX uq_memes_source_external_id
    ON memes (source, source_channel, external_id)
    NULLS NOT DISTINCT
    WHERE external_id IS NOT NULL;
