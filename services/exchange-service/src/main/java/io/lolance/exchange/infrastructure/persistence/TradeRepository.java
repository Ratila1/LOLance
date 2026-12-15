package io.lolance.exchange.infrastructure.persistence;

import io.lolance.exchange.domain.enums.TradeKind;
import io.lolance.exchange.domain.model.Trade;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static io.lolance.exchange.infrastructure.jooq.tables.Trades.TRADES;

@Repository
public class TradeRepository {
    private final DSLContext dsl;

    public TradeRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    public void insert(Trade trade) {
        dsl.insertInto(TRADES)
                .set(TRADES.ID, trade.id())
                .set(TRADES.TICKER, trade.ticker())
                .set(TRADES.SEQUENCE, trade.sequence())
                .set(TRADES.PRICE_MINOR, trade.priceMinor())
                .set(TRADES.QUANTITY, trade.quantity())
                .set(TRADES.BUYER_ID, trade.buyerId())
                .set(TRADES.SELLER_ID, trade.sellerId())
                .set(TRADES.BUY_ORDER_ID, trade.buyOrderId())
                .set(TRADES.SELL_ORDER_ID, trade.sellOrderId())
                .set(TRADES.KIND, trade.kind().name())
                .set(TRADES.EXECUTED_AT, trade.executedAt().atOffset(ZoneOffset.UTC))
                .execute();
    }

    public long nextSequence(String ticker) {
        Long max = dsl.select(DSL.max(TRADES.SEQUENCE))
                .from(TRADES)
                .where(TRADES.TICKER.eq(ticker))
                .fetchOne(0, Long.class);
        return (max == null ? 0L : max) + 1L;
    }

    public List<Trade> findByTicker(String ticker, int limit, long offset) {
        if (ticker == null || ticker.isBlank()) {
            return findAllRecent(limit, offset);
        }
        return dsl.selectFrom(TRADES)
                .where(TRADES.TICKER.eq(ticker))
                .orderBy(TRADES.EXECUTED_AT.desc(), TRADES.SEQUENCE.desc())
                .limit(limit)
                .offset(offset)
                .fetch(this::map);
    }

    public List<Trade> findAllRecent(int limit, long offset) {
        return dsl.selectFrom(TRADES)
                .orderBy(TRADES.EXECUTED_AT.desc(), TRADES.SEQUENCE.desc())
                .limit(limit)
                .offset(offset)
                .fetch(this::map);
    }

    public List<Trade> findByPlayerId(UUID playerId, int limit, long offset) {
        return dsl.selectFrom(TRADES)
                .where(TRADES.BUYER_ID.eq(playerId).or(TRADES.SELLER_ID.eq(playerId)))
                .orderBy(TRADES.EXECUTED_AT.desc(), TRADES.SEQUENCE.desc())
                .limit(limit)
                .offset(offset)
                .fetch(this::map);
    }

    public List<Trade> findByTickerAndPlayerId(String ticker, UUID playerId, int limit, long offset) {
        return dsl.selectFrom(TRADES)
                .where(TRADES.TICKER.eq(ticker))
                .and(TRADES.BUYER_ID.eq(playerId).or(TRADES.SELLER_ID.eq(playerId)))
                .orderBy(TRADES.EXECUTED_AT.desc(), TRADES.SEQUENCE.desc())
                .limit(limit)
                .offset(offset)
                .fetch(this::map);
    }

    private Trade map(Record r) {
        return new Trade(
                r.get(TRADES.ID),
                r.get(TRADES.TICKER),
                r.get(TRADES.SEQUENCE),
                r.get(TRADES.PRICE_MINOR),
                r.get(TRADES.QUANTITY),
                r.get(TRADES.BUYER_ID),
                r.get(TRADES.SELLER_ID),
                r.get(TRADES.BUY_ORDER_ID),
                r.get(TRADES.SELL_ORDER_ID),
                TradeKind.valueOf(r.get(TRADES.KIND)),
                r.get(TRADES.EXECUTED_AT).toInstant()
        );
    }
}
