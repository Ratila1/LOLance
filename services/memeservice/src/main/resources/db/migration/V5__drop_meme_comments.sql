DROP TABLE IF EXISTS meme_comments;

ALTER TABLE memes
    DROP COLUMN IF EXISTS comments_count;
