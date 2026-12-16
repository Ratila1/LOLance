CREATE TABLE outbox_events (
    id         UUID         PRIMARY KEY,
    topic      VARCHAR(128) NOT NULL,
    event_key  VARCHAR(255) NOT NULL,
    event_type VARCHAR(128) NOT NULL,
    payload    TEXT         NOT NULL,
    created_at TIMESTAMPTZ  NOT NULL DEFAULT now()
);
