-- V3__jooq_query_indexes.sql - index for LinkCodeService.issue(playerId) delete-by-player lookup
CREATE INDEX idx_link_codes_player_id ON link_codes(player_id);
