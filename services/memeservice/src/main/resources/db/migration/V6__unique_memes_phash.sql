DROP INDEX IF EXISTS idx_memes_phash;

CREATE UNIQUE INDEX uq_memes_phash
    ON memes (phash)
    WHERE phash IS NOT NULL AND phash <> '';
