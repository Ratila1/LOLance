package io.lolance.exchange.infrastructure.persistence;

import io.lolance.exchange.domain.model.Position;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static io.lolance.exchange.infrastructure.jooq.tables.Positions.POSITIONS;

@Repository
public class PositionRepository {
    private final DSLContext dsl;

    // Not in jOOQ codegen until V8 is applied to the live DB used for codegen.
    private static final Field<Long> COST_MINOR = DSL.field("cost_minor", Long.class);

    public PositionRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    public Optional<Position> find(UUID playerId, String ticker) {
        return dsl.select(POSITIONS.PLAYER_ID, POSITIONS.TICKER, POSITIONS.QUANTITY,
                        POSITIONS.RESERVED_QUANTITY, POSITIONS.AVG_PRICE_MINOR, COST_MINOR)
                .from(POSITIONS)
                .where(POSITIONS.PLAYER_ID.eq(playerId).and(POSITIONS.TICKER.eq(ticker)))
                .fetchOptional(this::map);
    }

    public Optional<Position> findForUpdate(UUID playerId, String ticker) {
        return dsl.select(POSITIONS.PLAYER_ID, POSITIONS.TICKER, POSITIONS.QUANTITY,
                        POSITIONS.RESERVED_QUANTITY, POSITIONS.AVG_PRICE_MINOR, COST_MINOR)
                .from(POSITIONS)
                .where(POSITIONS.PLAYER_ID.eq(playerId).and(POSITIONS.TICKER.eq(ticker)))
                .forUpdate()
                .fetchOptional(this::map);
    }

    public void upsert(Position position) {
        dsl.insertInto(POSITIONS)
                .set(POSITIONS.PLAYER_ID, position.playerId())
                .set(POSITIONS.TICKER, position.ticker())
                .set(POSITIONS.QUANTITY, position.quantity())
                .set(POSITIONS.RESERVED_QUANTITY, position.reservedQuantity())
                .set(POSITIONS.AVG_PRICE_MINOR, position.avgPriceMinor())
                .set(COST_MINOR, position.costMinor())
                .onConflict(POSITIONS.PLAYER_ID, POSITIONS.TICKER)
                .doUpdate()
                .set(POSITIONS.QUANTITY, position.quantity())
                .set(POSITIONS.RESERVED_QUANTITY, position.reservedQuantity())
                .set(POSITIONS.AVG_PRICE_MINOR, position.avgPriceMinor())
                .set(COST_MINOR, position.costMinor())
                .execute();
    }

    public List<Position> findByPlayerId(UUID playerId) {
        return dsl.select(POSITIONS.PLAYER_ID, POSITIONS.TICKER, POSITIONS.QUANTITY,
                        POSITIONS.RESERVED_QUANTITY, POSITIONS.AVG_PRICE_MINOR, COST_MINOR)
                .from(POSITIONS)
                .where(POSITIONS.PLAYER_ID.eq(playerId))
                .orderBy(POSITIONS.TICKER.asc())
                .fetch(this::map);
    }

    public List<Position> findNonZeroByPlayerIds(Collection<UUID> playerIds) {
        if (playerIds == null || playerIds.isEmpty()) {
            return List.of();
        }
        return dsl.select(POSITIONS.PLAYER_ID, POSITIONS.TICKER, POSITIONS.QUANTITY,
                        POSITIONS.RESERVED_QUANTITY, POSITIONS.AVG_PRICE_MINOR, COST_MINOR)
                .from(POSITIONS)
                .where(POSITIONS.PLAYER_ID.in(playerIds).and(POSITIONS.QUANTITY.gt(0L)))
                .orderBy(POSITIONS.PLAYER_ID.asc(), POSITIONS.TICKER.asc())
                .fetch(this::map);
    }

    public List<Position> findByTickerForUpdate(String ticker) {
        return dsl.select(POSITIONS.PLAYER_ID, POSITIONS.TICKER, POSITIONS.QUANTITY,
                        POSITIONS.RESERVED_QUANTITY, POSITIONS.AVG_PRICE_MINOR, COST_MINOR)
                .from(POSITIONS)
                .where(POSITIONS.TICKER.eq(ticker))
                .orderBy(POSITIONS.PLAYER_ID.asc())
                .forUpdate()
                .fetch(this::map);
    }

    private Position map(org.jooq.Record r) {
        Long cost = r.get(COST_MINOR);
        long quantity = r.get(POSITIONS.QUANTITY);
        if (cost == null) {
            // Pre-V8 rows / null column: fall back to stored (truncated) average.
            Long avg = r.get(POSITIONS.AVG_PRICE_MINOR);
            cost = (avg == null ? 0L : avg) * quantity;
        }
        return new Position(
                r.get(POSITIONS.PLAYER_ID),
                r.get(POSITIONS.TICKER),
                quantity,
                r.get(POSITIONS.RESERVED_QUANTITY),
                cost
        );
    }
}
