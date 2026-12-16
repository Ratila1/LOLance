-- V2__daily_stats_by_player.sql - align daily_stats with (day, player_id) per user-spec

DROP TABLE IF EXISTS daily_stats;

CREATE TABLE daily_stats (
    "day" DATE NOT NULL,
    player_id UUID NOT NULL,
    trades_count INT NOT NULL DEFAULT 0,
    volume_minor BIGINT NOT NULL DEFAULT 0,
    PRIMARY KEY ("day", player_id)
);
