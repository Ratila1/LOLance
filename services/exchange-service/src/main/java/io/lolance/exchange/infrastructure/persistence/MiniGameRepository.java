package io.lolance.exchange.infrastructure.persistence;

import io.lolance.exchange.domain.enums.MiniGameType;
import io.lolance.exchange.domain.model.MiniGameRound;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Raw SQL repository for mini-games tables so builds remain independent of live jOOQ codegen timing.
 */
@Repository
public class MiniGameRepository {
    private final DSLContext dsl;

    public MiniGameRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    public void insertRound(MiniGameRound round) {
        OffsetDateTime createdAt = round.createdAt().atOffset(ZoneOffset.UTC);
        dsl.execute(
                """
                INSERT INTO mini_game_rounds (
                    id, player_id, game_type, stake_minor, payout_minor, net_minor, won,
                    multiplier_bps, selection, outcome_code, outcome_detail,
                    balance_after_minor, treasury_balance_after_minor, idempotency_key, created_at
                ) VALUES (?::uuid, ?::uuid, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::timestamptz)
                """,
                round.id(),
                round.playerId(),
                round.gameType().name(),
                round.stakeMinor(),
                round.payoutMinor(),
                round.netMinor(),
                round.won(),
                round.multiplierBps(),
                round.selection(),
                round.outcomeCode(),
                round.outcomeDetail(),
                round.balanceAfterMinor(),
                round.treasuryBalanceAfterMinor(),
                round.idempotencyKey(),
                createdAt
        );
    }

    public Optional<MiniGameRound> findByPlayerAndIdempotencyKey(UUID playerId, String idempotencyKey) {
        Record r = dsl.fetchOne(
                """
                SELECT id, player_id, game_type, stake_minor, payout_minor, net_minor, won,
                       multiplier_bps, selection, outcome_code, outcome_detail,
                       balance_after_minor, treasury_balance_after_minor, idempotency_key, created_at
                FROM mini_game_rounds
                WHERE player_id = ?::uuid AND idempotency_key = ?
                """,
                playerId,
                idempotencyKey
        );
        return Optional.ofNullable(r).map(MiniGameRepository::mapRound);
    }

    public List<MiniGameRound> findRecentByPlayer(UUID playerId, MiniGameType gameType, int limit) {
        if (gameType == null) {
            return dsl.resultQuery(
                    """
                    SELECT id, player_id, game_type, stake_minor, payout_minor, net_minor, won,
                           multiplier_bps, selection, outcome_code, outcome_detail,
                           balance_after_minor, treasury_balance_after_minor, idempotency_key, created_at
                    FROM mini_game_rounds
                    WHERE player_id = ?::uuid
                    ORDER BY created_at DESC, id DESC
                    LIMIT ?
                    """,
                    playerId,
                    limit
            ).fetch(MiniGameRepository::mapRound);
        }
        return dsl.resultQuery(
                """
                SELECT id, player_id, game_type, stake_minor, payout_minor, net_minor, won,
                       multiplier_bps, selection, outcome_code, outcome_detail,
                       balance_after_minor, treasury_balance_after_minor, idempotency_key, created_at
                FROM mini_game_rounds
                WHERE player_id = ?::uuid AND game_type = ?
                ORDER BY created_at DESC, id DESC
                LIMIT ?
                """,
                playerId,
                gameType.name(),
                limit
        ).fetch(MiniGameRepository::mapRound);
    }

    public PlayerStats computePlayerStats(UUID playerId) {
        Record r = dsl.fetchOne(
                """
                SELECT
                    COUNT(*)::bigint AS total_rounds,
                    COUNT(*) FILTER (WHERE won)::bigint AS won_rounds,
                    COALESCE(SUM(stake_minor), 0)::bigint AS total_wagered_minor,
                    COALESCE(SUM(payout_minor), 0)::bigint AS total_payout_minor,
                    COALESCE(SUM(net_minor), 0)::bigint AS net_profit_minor,
                    COALESCE(MAX(payout_minor), 0)::bigint AS biggest_win_minor
                FROM mini_game_rounds
                WHERE player_id = ?::uuid
                """,
                playerId
        );
        if (r == null) {
            return new PlayerStats(0L, 0L, 0L, 0L, 0L, 0L);
        }
        return new PlayerStats(
                toLong(r.get("total_rounds")),
                toLong(r.get("won_rounds")),
                toLong(r.get("total_wagered_minor")),
                toLong(r.get("total_payout_minor")),
                toLong(r.get("net_profit_minor")),
                toLong(r.get("biggest_win_minor"))
        );
    }

    /**
     * Atomically marks the one-shot System Treasury seed as applied.
     * Returns true only for the single winning caller across restarts and replicas.
     */
    public boolean tryClaimTreasurySeed(long seedMinor, Instant now) {
        Record inserted = dsl.fetchOne(
                """
                INSERT INTO mini_game_treasury_seed (id, seeded_minor, seeded_at)
                VALUES (1, ?, ?::timestamptz)
                ON CONFLICT (id) DO NOTHING
                RETURNING id
                """,
                seedMinor,
                now.atOffset(ZoneOffset.UTC)
        );
        return inserted != null;
    }

    private static MiniGameRound mapRound(Record r) {
        OffsetDateTime odt = r.get("created_at", OffsetDateTime.class);
        return new MiniGameRound(
                r.get("id", UUID.class),
                r.get("player_id", UUID.class),
                MiniGameType.valueOf(r.get("game_type", String.class)),
                toLong(r.get("stake_minor")),
                toLong(r.get("payout_minor")),
                toLong(r.get("net_minor")),
                Boolean.TRUE.equals(r.get("won", Boolean.class)),
                ((Number) r.get("multiplier_bps")).intValue(),
                r.get("selection", String.class),
                r.get("outcome_code", String.class),
                r.get("outcome_detail", String.class),
                toLong(r.get("balance_after_minor")),
                toLong(r.get("treasury_balance_after_minor")),
                r.get("idempotency_key", String.class),
                odt == null ? Instant.now() : odt.toInstant()
        );
    }

    private static long toLong(Object value) {
        if (value == null) return 0L;
        if (value instanceof Number n) return n.longValue();
        return Long.parseLong(value.toString());
    }

    public record PlayerStats(
            long totalRounds,
            long wonRounds,
            long totalWageredMinor,
            long totalPayoutMinor,
            long netProfitMinor,
            long biggestWinMinor
    ) {
    }
}
