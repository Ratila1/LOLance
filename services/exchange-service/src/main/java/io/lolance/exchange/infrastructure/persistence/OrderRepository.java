package io.lolance.exchange.infrastructure.persistence;

import io.lolance.exchange.domain.enums.OrderSide;
import io.lolance.exchange.domain.enums.OrderStatus;
import io.lolance.exchange.domain.enums.OrderType;
import io.lolance.exchange.domain.model.Order;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static io.lolance.exchange.infrastructure.jooq.tables.Orders.ORDERS;

@Repository
public class OrderRepository {
    private final DSLContext dsl;

    public OrderRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    public void insert(Order order) {
        dsl.insertInto(ORDERS)
                .set(ORDERS.ID, order.id())
                .set(ORDERS.PLAYER_ID, order.playerId())
                .set(ORDERS.TICKER, order.ticker())
                .set(ORDERS.SIDE, order.side().name())
                .set(ORDERS.TYPE, order.type().name())
                .set(ORDERS.QUANTITY, order.quantity())
                .set(ORDERS.PRICE_MINOR, order.priceMinor())
                .set(ORDERS.FILLED_QUANTITY, order.filledQuantity())
                .set(ORDERS.STATUS, order.status().name())
                .set(ORDERS.SEQ, order.seq())
                .set(ORDERS.CREATED_AT, order.createdAt().atOffset(ZoneOffset.UTC))
                .set(ORDERS.UPDATED_AT, order.updatedAt().atOffset(ZoneOffset.UTC))
                .execute();
    }

    public Optional<Order> findById(UUID orderId) {
        return dsl.selectFrom(ORDERS)
                .where(ORDERS.ID.eq(orderId))
                .fetchOptional(this::map);
    }

    public Optional<Order> findByIdForUpdate(UUID orderId) {
        return dsl.selectFrom(ORDERS)
                .where(ORDERS.ID.eq(orderId))
                .forUpdate()
                .fetchOptional(this::map);
    }

    public List<Order> findByPlayer(UUID playerId, OrderStatus status, String ticker, int limit, int offset) {
        var query = dsl.selectFrom(ORDERS)
                .where(ORDERS.PLAYER_ID.eq(playerId));
        if (status != null) {
            query = query.and(ORDERS.STATUS.eq(status.name()));
        }
        if (ticker != null && !ticker.isBlank()) {
            query = query.and(ORDERS.TICKER.eq(ticker));
        }
        return query.orderBy(ORDERS.CREATED_AT.desc(), ORDERS.ID.desc())
                .limit(limit)
                .offset(offset)
                .fetch(this::map);
    }

    public List<Order> findOpenByTickerAndSideForUpdate(String ticker, OrderSide side) {
        var condition = ORDERS.TICKER.eq(ticker)
                .and(ORDERS.SIDE.eq(side.name()))
                .and(ORDERS.STATUS.in(OrderStatus.OPEN.name(), OrderStatus.PARTIALLY_FILLED.name()));
        var ordered = side == OrderSide.BUY
                ? dsl.selectFrom(ORDERS).where(condition).orderBy(ORDERS.PRICE_MINOR.desc(), ORDERS.SEQ.asc(), ORDERS.CREATED_AT.asc())
                : dsl.selectFrom(ORDERS).where(condition).orderBy(ORDERS.PRICE_MINOR.asc(), ORDERS.SEQ.asc(), ORDERS.CREATED_AT.asc());
        return ordered.forUpdate().fetch(this::map);
    }

    public List<Order> findOpenByTickerForUpdate(String ticker) {
        return dsl.selectFrom(ORDERS)
                .where(ORDERS.TICKER.eq(ticker)
                        .and(ORDERS.STATUS.in(OrderStatus.OPEN.name(), OrderStatus.PARTIALLY_FILLED.name())))
                .orderBy(ORDERS.CREATED_AT.asc(), ORDERS.ID.asc())
                .forUpdate()
                .fetch(this::map);
    }

    public List<Order> findOpenByTicker(String ticker, OrderSide side, int depth) {
        var condition = ORDERS.TICKER.eq(ticker)
                .and(ORDERS.SIDE.eq(side.name()))
                .and(ORDERS.STATUS.in(OrderStatus.OPEN.name(), OrderStatus.PARTIALLY_FILLED.name()));
        var ordered = side == OrderSide.BUY
                ? dsl.selectFrom(ORDERS).where(condition).orderBy(ORDERS.PRICE_MINOR.desc(), ORDERS.SEQ.asc(), ORDERS.CREATED_AT.asc())
                : dsl.selectFrom(ORDERS).where(condition).orderBy(ORDERS.PRICE_MINOR.asc(), ORDERS.SEQ.asc(), ORDERS.CREATED_AT.asc());
        return ordered.limit(depth).fetch(this::map);
    }

    public long nextSeq(String ticker) {
        Long max = dsl.select(DSL.max(ORDERS.SEQ))
                .from(ORDERS)
                .where(ORDERS.TICKER.eq(ticker))
                .fetchOne(0, Long.class);
        return (max == null ? 0L : max) + 1L;
    }

    public void updateAfterFill(UUID orderId, long filledQuantity, OrderStatus status, Instant updatedAt) {
        dsl.update(ORDERS)
                .set(ORDERS.FILLED_QUANTITY, filledQuantity)
                .set(ORDERS.STATUS, status.name())
                .set(ORDERS.UPDATED_AT, updatedAt.atOffset(ZoneOffset.UTC))
                .where(ORDERS.ID.eq(orderId))
                .execute();
    }

    public void updateStatus(UUID orderId, OrderStatus status, Instant updatedAt) {
        dsl.update(ORDERS)
                .set(ORDERS.STATUS, status.name())
                .set(ORDERS.UPDATED_AT, updatedAt.atOffset(ZoneOffset.UTC))
                .where(ORDERS.ID.eq(orderId))
                .execute();
    }

    private Order map(Record r) {
        return new Order(
                r.get(ORDERS.ID),
                r.get(ORDERS.PLAYER_ID),
                r.get(ORDERS.TICKER),
                OrderSide.valueOf(r.get(ORDERS.SIDE)),
                OrderType.valueOf(r.get(ORDERS.TYPE)),
                r.get(ORDERS.QUANTITY),
                r.get(ORDERS.PRICE_MINOR),
                r.get(ORDERS.FILLED_QUANTITY),
                OrderStatus.valueOf(r.get(ORDERS.STATUS)),
                r.get(ORDERS.SEQ),
                r.get(ORDERS.CREATED_AT).toInstant(),
                r.get(ORDERS.UPDATED_AT).toInstant()
        );
    }
}
