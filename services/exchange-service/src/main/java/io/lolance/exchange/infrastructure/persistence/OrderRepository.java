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
import java.time.OffsetDateTime;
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
                .set(ORDERS.STATUS_REASON, order.statusReason())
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

    public List<Order> findByPlayer(UUID playerId, OrderStatus status, String ticker, int limit, long offset) {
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

    /**
     * Bounded opposite-book prefix for update: only rows (in book order) whose
     * cumulative remaining quantity covers {@code neededQty}, including the
     * first crossing row even if it alone exceeds needed. The aggressor's own
     * orders are excluded from the window sum (matcher skips self-trades, so
     * counting them would under-fetch). Price direction is derived from the
     * enum only — no user input reaches the SQL text.
     */
    public List<Order> findOppositePrefixForUpdate(String ticker, OrderSide oppositeSide,
                                                   UUID aggressorPlayerId, long neededQty) {
        if (neededQty <= 0) {
            return List.of();
        }
        String priceDir = oppositeSide == OrderSide.BUY ? "DESC" : "ASC";
        String sql = """
                select o.id, o.player_id, o.ticker, o.side, o.type, o.quantity, o.price_minor,
                       o.filled_quantity, o.status, o.status_reason, o.seq, o.created_at, o.updated_at
                from orders o
                where o.id in (
                    select c.id from (
                        select id,
                               (quantity - filled_quantity) as remaining_qty,
                               row_number() over (order by price_minor %s, seq asc, created_at asc) as rn,
                               sum(quantity - filled_quantity) over (order by price_minor %s, seq asc, created_at asc) as cum
                        from orders
                        where ticker = ?
                          and side = ?
                          and status in ('OPEN', 'PARTIALLY_FILLED')
                          and player_id <> ?
                          and price_minor is not null
                    ) c
                    where c.cum <= ? or c.rn = 1 or (c.cum - c.remaining_qty) < ?
                )
                  and o.status in ('OPEN', 'PARTIALLY_FILLED')
                order by o.price_minor %s, o.seq asc, o.created_at asc
                for update of o
                """.formatted(priceDir, priceDir, priceDir);
        return dsl.resultQuery(sql, ticker, oppositeSide.name(), aggressorPlayerId, neededQty, neededQty)
                .fetch(this::mapRaw);
    }

    /** SQL-side order-book levels: GROUP BY price, LIMIT depth. */
    public List<Level> aggregateLevels(String ticker, OrderSide side, int depth) {
        String priceDir = side == OrderSide.BUY ? "DESC" : "ASC";
        String sql = """
                select price_minor as price_minor,
                       sum(quantity - filled_quantity) as qty
                from orders
                where ticker = ?
                  and side = ?
                  and status in ('OPEN', 'PARTIALLY_FILLED')
                  and price_minor is not null
                group by price_minor
                order by price_minor %s
                limit ?
                """.formatted(priceDir);
        return dsl.resultQuery(sql, ticker, side.name(), depth).fetch(r -> {
            Object price = r.get("price_minor");
            Object qty = r.get("qty");
            return new Level(price instanceof Number n ? n.longValue() : 0L,
                    qty instanceof Number n ? n.longValue() : 0L);
        });
    }

    public record Level(long priceMinor, long quantity) {}

    /**
     * Open quantity per ticker and side in one grouped query. Feeds the
     * exchange_orderbook_depth gauge (see OrderBookDepthMetrics).
     */
    public List<TickerSideDepth> sumOpenQuantityByTickerAndSide() {
        String sql = """
                select ticker, side, sum(quantity - filled_quantity) as qty
                from orders
                where status in ('OPEN', 'PARTIALLY_FILLED')
                group by ticker, side
                """;
        return dsl.resultQuery(sql).fetch(r -> {
            Object qty = r.get("qty");
            return new TickerSideDepth(
                    r.get("ticker", String.class),
                    OrderSide.valueOf(r.get("side", String.class)),
                    qty instanceof Number n ? n.longValue() : 0L);
        });
    }

    public record TickerSideDepth(String ticker, OrderSide side, long quantity) {}

    public List<Order> findOpenByPlayer(UUID playerId) {
        return dsl.selectFrom(ORDERS)
                .where(ORDERS.PLAYER_ID.eq(playerId)
                        .and(ORDERS.STATUS.in(OrderStatus.OPEN.name(), OrderStatus.PARTIALLY_FILLED.name())))
                .orderBy(ORDERS.TICKER.asc(), ORDERS.CREATED_AT.asc(), ORDERS.ID.asc())
                .fetch(this::map);
    }

    public List<Order> findOpenByTickerForUpdate(String ticker) {
        return dsl.selectFrom(ORDERS)
                .where(ORDERS.TICKER.eq(ticker)
                        .and(ORDERS.STATUS.in(OrderStatus.OPEN.name(), OrderStatus.PARTIALLY_FILLED.name())))
                .orderBy(ORDERS.CREATED_AT.asc(), ORDERS.ID.asc())
                .forUpdate()
                .fetch(this::map);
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

    public void updateStatusAndReason(UUID orderId, OrderStatus status, String reason, Instant updatedAt) {
        dsl.update(ORDERS)
                .set(ORDERS.STATUS, status.name())
                .set(ORDERS.STATUS_REASON, reason)
                .set(ORDERS.UPDATED_AT, updatedAt.atOffset(ZoneOffset.UTC))
                .where(ORDERS.ID.eq(orderId))
                .execute();
    }

    private Order mapRaw(Record r) {
        return new Order(
                r.get("id", UUID.class),
                r.get("player_id", UUID.class),
                r.get("ticker", String.class),
                OrderSide.valueOf(r.get("side", String.class)),
                OrderType.valueOf(r.get("type", String.class)),
                ((Number) r.get("quantity")).longValue(),
                r.get("price_minor") == null ? null : ((Number) r.get("price_minor")).longValue(),
                ((Number) r.get("filled_quantity")).longValue(),
                OrderStatus.valueOf(r.get("status", String.class)),
                ((Number) r.get("seq")).longValue(),
                r.get("created_at", OffsetDateTime.class).toInstant(),
                r.get("updated_at", OffsetDateTime.class).toInstant(),
                r.get("status_reason", String.class)
        );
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
                r.get(ORDERS.UPDATED_AT).toInstant(),
                r.get(ORDERS.STATUS_REASON)
        );
    }
}
