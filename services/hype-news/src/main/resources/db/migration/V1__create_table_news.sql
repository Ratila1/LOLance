CREATE TABLE news_position_counter (
    id smallint PRIMARY KEY CHECK (id = 1),
    last_position bigint NOT NULL CHECK (last_position >= 0)
);

INSERT INTO news_position_counter (id, last_position) VALUES (1, 0);

CREATE FUNCTION next_news_position()
RETURNS bigint
LANGUAGE sql VOLATILE
AS $$
    -- This row stays locked until the transaction inserting the news ends.
    UPDATE news_position_counter
    SET last_position = last_position + 1
    WHERE id = 1
    RETURNING last_position;
$$;

CREATE TABLE news (
    news_id UUID PRIMARY KEY NOT NULL ,
    position bigint DEFAULT next_news_position() NOT NULL UNIQUE,
    external_meme_id text,
    type text NOT NULL check (type in ('BANNED', 'TRENDING', 'MENTIONED') ),
    description text NOT NULL,
    headline text NOT NULL,
    published_at timestamptz DEFAULT CURRENT_TIMESTAMP NOT NULL
);
