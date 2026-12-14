package io.lolance.exchange.infrastructure.persistence;

import io.lolance.exchange.domain.model.Position;
import org.jooq.DSLContext;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static io.lolance.exchange.infrastructure.jooq.tables.Positions.POSITIONS;

@Repository
public class PositionRepository {
    private final DSLContext dsl;

    public PositionRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    public Optional<Position> find(UUID playerId, String ticker) {
        return dsl.selectFrom(POSITIONS)
                .where(POSITIONS.PLAYER_ID.eq(playerId).and(POSITIONS.TICKER.eq(ticker)))
                .fetchOptional(this::map);
    }

    public Optional<Position> findForUpdate(UUID playerId, String ticker) {
        return dsl.selectFrom(POSITIONS)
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
                .onConflict(POSITIONS.PLAYER_ID, POSITIONS.TICKER)
                .doUpdate()
                .set(POSITIONS.QUANTITY, position.quantity())
                .set(POSITIONS.RESERVED_QUANTITY, position.reservedQuantity())
                .set(POSITIONS.AVG_PRICE_MINOR, position.avgPriceMinor())
                .execute();
    }

    public List<Position> findByPlayerId(UUID playerId) {
        return dsl.selectFrom(POSITIONS)
                .where(POSITIONS.PLAYER_ID.eq(playerId))
                .orderBy(POSITIONS.TICKER.asc())
                .fetch(this::map);
    }

    public List<Position> findByTickerForUpdate(String ticker) {
        return dsl.selectFrom(POSITIONS)
                .where(POSITIONS.TICKER.eq(ticker))
                .orderBy(POSITIONS.PLAYER_ID.asc())
                .forUpdate()
                .fetch(this::map);
    }

    private Position map(org.jooq.Record r) {
        return new Position(
                r.get(POSITIONS.PLAYER_ID),
                r.get(POSITIONS.TICKER),
                r.get(POSITIONS.QUANTITY),
                r.get(POSITIONS.RESERVED_QUANTITY),
                r.get(POSITIONS.AVG_PRICE_MINOR)
        );
    }
}
