package io.lolance.exchange.infrastructure.persistence;

import io.lolance.exchange.domain.enums.PlayerKind;
import io.lolance.exchange.domain.enums.PlayerStatus;
import io.lolance.exchange.domain.model.Player;
import org.jooq.DSLContext;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static io.lolance.exchange.infrastructure.jooq.tables.Players.PLAYERS;

@Repository
public class PlayerRepository {
    private final DSLContext dsl;

    public PlayerRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    public void insert(Player player) {
        dsl.insertInto(PLAYERS)
                .set(PLAYERS.ID, player.id())
                .set(PLAYERS.DISPLAY_NAME, player.displayName())
                .set(PLAYERS.KIND, player.kind().name())
                .set(PLAYERS.STATUS, player.status().name())
                .set(PLAYERS.AVATAR_URL, player.avatarUrl())
                .set(PLAYERS.BIO, player.bio())
                .set(PLAYERS.CREATED_AT, player.createdAt().atOffset(java.time.ZoneOffset.UTC))
                .set(PLAYERS.UPDATED_AT, player.updatedAt().atOffset(java.time.ZoneOffset.UTC))
                .execute();
    }

    public Optional<Player> findById(UUID playerId) {
        return dsl.selectFrom(PLAYERS)
                .where(PLAYERS.ID.eq(playerId))
                .fetchOptional(r -> new Player(
                        r.getId(),
                        r.getDisplayName(),
                        PlayerKind.valueOf(r.getKind()),
                        PlayerStatus.valueOf(r.getStatus()),
                        r.getAvatarUrl(),
                        r.getBio(),
                        r.getCreatedAt().toInstant(),
                        r.getUpdatedAt().toInstant()
                ));
    }

    public Optional<Player> findFirstByKind(PlayerKind kind) {
        return dsl.selectFrom(PLAYERS)
                .where(PLAYERS.KIND.eq(kind.name()))
                .orderBy(PLAYERS.CREATED_AT.asc())
                .limit(1)
                .fetchOptional(r -> new Player(
                        r.getId(),
                        r.getDisplayName(),
                        PlayerKind.valueOf(r.getKind()),
                        PlayerStatus.valueOf(r.getStatus()),
                        r.getAvatarUrl(),
                        r.getBio(),
                        r.getCreatedAt().toInstant(),
                        r.getUpdatedAt().toInstant()
                ));
    }

    public void updateStatus(UUID playerId, PlayerStatus status) {
        dsl.update(PLAYERS)
                .set(PLAYERS.STATUS, status.name())
                .set(PLAYERS.UPDATED_AT, Instant.now().atOffset(java.time.ZoneOffset.UTC))
                .where(PLAYERS.ID.eq(playerId))
                .execute();
    }

    public void updateAvatarUrl(UUID playerId, String avatarUrl) {
        dsl.update(PLAYERS)
                .set(PLAYERS.AVATAR_URL, avatarUrl)
                .set(PLAYERS.UPDATED_AT, Instant.now().atOffset(java.time.ZoneOffset.UTC))
                .where(PLAYERS.ID.eq(playerId))
                .execute();
    }
}
