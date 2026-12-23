package io.lolance.exchange.application.core;

import java.util.stream.Collectors;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import io.lolance.exchange.api.dto.ExchangeDtos;
import io.lolance.exchange.api.error.ApiException;
import io.lolance.exchange.domain.enums.InstrumentStatus;
import io.lolance.exchange.domain.enums.OrderSide;
import io.lolance.exchange.domain.enums.OrderStatus;
import io.lolance.exchange.domain.enums.OrderType;
import io.lolance.exchange.domain.enums.TradeKind;
import io.lolance.exchange.domain.model.Account;
import io.lolance.exchange.domain.model.IdempotencyKey;
import io.lolance.exchange.domain.model.Instrument;
import io.lolance.exchange.domain.model.Order;
import io.lolance.exchange.domain.model.OutboxMessage;
import io.lolance.exchange.domain.model.Position;
import io.lolance.exchange.domain.model.Trade;
import io.lolance.exchange.infrastructure.persistence.AccountRepository;
import io.lolance.exchange.infrastructure.persistence.IdempotencyKeyRepository;
import io.lolance.exchange.infrastructure.persistence.InstrumentRepository;
import io.lolance.exchange.infrastructure.persistence.OrderRepository;
import io.lolance.exchange.infrastructure.persistence.OutboxRepository;
import io.lolance.exchange.infrastructure.persistence.PlayerRepository;
import io.lolance.exchange.infrastructure.persistence.PositionRepository;
import io.lolance.exchange.infrastructure.persistence.TradeRepository;
import io.lolance.exchange.infrastructure.tracing.TraceContextPropagator;
import io.lolance.exchange.infrastructure.websocket.OrderBookWebSocketHandler;
import io.lolance.exchange.infrastructure.websocket.TradeBroadcastPublisher;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.sql.SQLException;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

@Service
public class TradingService {
    private static final Logger log = LoggerFactory.getLogger(TradingService.class);
    private static final String TOPIC_TRADES = "trades";
    private static final String TOPIC_ORDERS = "orders";

    private final OrderRepository orderRepository;
    private final TradeRepository tradeRepository;
    private final AccountRepository accountRepository;
    private final PositionRepository positionRepository;
    private final InstrumentRepository instrumentRepository;
    private final IdempotencyKeyRepository idempotencyKeyRepository;
    private final OutboxRepository outboxRepository;
    private final TransactionTemplate tx;
    private final ObjectMapper objectMapper;
    private final TradeBroadcastPublisher broadcast;
    private final PlayerRepository playerRepository;
    private final MeterRegistry meterRegistry;
    private final TraceContextPropagator traceContextPropagator;
    private final MemeEventService memeEventService;
    private final int makerFeeBps;
    private final int takerFeeBps;
    private final long minLastPriceTradeQty;
    private final Counter idempotentReplaysTotal;
    private final Counter makerFeesCollectedTotal;
    private final Counter takerFeesCollectedTotal;
    // Striped locks: fixed array indexed by ticker hash — bounded memory
    // (no unbounded per-ticker map growth); unrelated tickers sharing a
    // stripe merely serialize briefly.
    private static final int TICKER_LOCK_STRIPES = 64;
    private final ReentrantLock[] tickerLocks = new ReentrantLock[TICKER_LOCK_STRIPES];

    {
        for (int i = 0; i < TICKER_LOCK_STRIPES; i++) {
            tickerLocks[i] = new ReentrantLock();
        }
    }

    private ReentrantLock stripeFor(String ticker) {
        return tickerLocks[Math.floorMod(ticker.hashCode(), TICKER_LOCK_STRIPES)];
    }

    public TradingService(OrderRepository orderRepository,
                          TradeRepository tradeRepository,
                          AccountRepository accountRepository,
                          PositionRepository positionRepository,
                          InstrumentRepository instrumentRepository,
                          IdempotencyKeyRepository idempotencyKeyRepository,
                          OutboxRepository outboxRepository,
                          TransactionTemplate tx,
                          ObjectMapper objectMapper,
                          TradeBroadcastPublisher broadcast,
                          PlayerRepository playerRepository,
                          MeterRegistry meterRegistry,
                          TraceContextPropagator traceContextPropagator,
                          MemeEventService memeEventService,
                          @Value("${exchange.fees.maker-bps:10}") int makerFeeBps,
                          @Value("${exchange.fees.taker-bps:10}") int takerFeeBps,
                          @Value("${exchange.market.min-last-price-qty:5}") long minLastPriceTradeQty) {
        if (makerFeeBps < 0 || makerFeeBps > 1000) {
            throw new IllegalArgumentException("exchange.fees.maker-bps must be in [0, 1000]");
        }
        if (takerFeeBps < 0 || takerFeeBps > 1000) {
            throw new IllegalArgumentException("exchange.fees.taker-bps must be in [0, 1000]");
        }
        if (minLastPriceTradeQty < 1) {
            throw new IllegalArgumentException("exchange.market.min-last-price-qty must be >= 1");
        }
        this.orderRepository = orderRepository;
        this.tradeRepository = tradeRepository;
        this.accountRepository = accountRepository;
        this.positionRepository = positionRepository;
        this.instrumentRepository = instrumentRepository;
        this.idempotencyKeyRepository = idempotencyKeyRepository;
        this.outboxRepository = outboxRepository;
        this.tx = tx;
        this.objectMapper = objectMapper;
        this.broadcast = broadcast;
        this.playerRepository = playerRepository;
        this.meterRegistry = meterRegistry;
        this.traceContextPropagator = traceContextPropagator;
        this.memeEventService = memeEventService;
        this.makerFeeBps = makerFeeBps;
        this.takerFeeBps = takerFeeBps;
        this.minLastPriceTradeQty = minLastPriceTradeQty;
        this.idempotentReplaysTotal = Counter.builder("exchange_idempotent_replays_total")
                .description("Total idempotent order placement replays")
                .register(meterRegistry);
        this.makerFeesCollectedTotal = Counter.builder("exchange_fees_collected_minor_total")
                .tag("role", "maker")
                .description("Total trading fees collected by the exchange (minor units)")
                .register(meterRegistry);
        this.takerFeesCollectedTotal = Counter.builder("exchange_fees_collected_minor_total")
                .tag("role", "taker")
                .description("Total trading fees collected by the exchange (minor units)")
                .register(meterRegistry);
    }

    public PlaceOrderResult placeOrder(UUID playerId, String idempotencyKey, ExchangeDtos.PlaceOrderRequest request) {
        if (playerId == null || request == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION", "playerId and request are required");
        }
        if (idempotencyKey == null || idempotencyKey.isBlank() || idempotencyKey.length() > 64) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION", "Idempotency-Key header is required (1-64 chars)");
        }
        String ticker = request.ticker();
        String requestHash = hashRequest(request);
        ReentrantLock lock = stripeFor(ticker);
        Timer.Sample sample = Timer.start(meterRegistry);
        String result = "error";
        lock.lock();
        try {
            // Fresh BroadcastBuffer per attempt; flushed only after tx.execute commits.
            // Deadlock/serialization failures retry the whole tx (inside); integrity
            // conflicts are NOT retried here and resolve via the catch below.
            PlaceOrderResult placed = executeWithDeadlockRetry(() -> {
                BroadcastBuffer broadcasts = new BroadcastBuffer();
                PlaceOrderResult r = tx.execute(status -> placeOrderTx(playerId, idempotencyKey, requestHash, request, broadcasts));
                broadcasts.flushTo(broadcast);
                return r;
            });
            result = placed.replayed() ? "idempotent_replay" : "accepted";
            if (placed.replayed()) {
                idempotentReplaysTotal.increment();
            }
            return placed;
        } catch (DataIntegrityViolationException | org.jooq.exception.DataAccessException e) {
            // Our tx rolled back (e.g. concurrent insert of the same idempotency key on
            // another ticker/instance hit the PK). Resolve against the committed winner.
            PlaceOrderResult replayed = resolveIdempotencyConflict(playerId, idempotencyKey, requestHash, e);
            result = "idempotent_replay";
            idempotentReplaysTotal.increment();
            return replayed;
        } catch (ArithmeticException e) {
            result = "rejected_4xx";
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION",
                    "Order amount overflow: quantity/price too large");
        } catch (ApiException e) {
            result = e.status().is4xxClientError() ? "rejected_4xx" : "error";
            throw e;
        } catch (RuntimeException e) {
            result = "error";
            throw e;
        } finally {
            lock.unlock();
            // No "ticker" tag: raw ticker is unbounded cardinality (no registry gate).
            sample.stop(Timer.builder("exchange_match_duration_seconds")
                    .description("Order placement/matching latency")
                    .register(meterRegistry));
            meterRegistry.counter("exchange_orders_total",
                    "type", request.type().name(),
                    "side", request.side().name(),
                    "result", result).increment();
        }
    }

    public ExchangeDtos.OrderResponse cancelOrder(UUID playerId, UUID orderId) {
        if (playerId == null || orderId == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION", "playerId and orderId are required");
        }
        // We need ticker lock; load order first to know ticker.
        Order existing = orderRepository.findById(orderId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "Order not found: " + orderId));
        if (!existing.playerId().equals(playerId)) {
            // hide existence? spec says 404/409; better 404
            throw new ApiException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "Order not found: " + orderId);
        }
        ReentrantLock lock = stripeFor(existing.ticker());
        lock.lock();
        try {
            return executeWithDeadlockRetry(() -> {
                BroadcastBuffer broadcasts = new BroadcastBuffer();
                ExchangeDtos.OrderResponse cancelled = tx.execute(status -> cancelOrderTx(playerId, orderId, broadcasts));
                broadcasts.flushTo(broadcast);
                return cancelled;
            });
        } finally {
            lock.unlock();
        }
    }

    public ExchangeDtos.OrderResponse getOrder(UUID playerId, UUID orderId) {
        if (playerId == null || orderId == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION", "playerId and orderId are required");
        }
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "Order not found: " + orderId));
        if (!order.playerId().equals(playerId)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "Order not found: " + orderId);
        }
        return toOrderResponse(order);
    }

    public List<ExchangeDtos.BatchPlaceItemResult> placeOrdersBatch(
            UUID playerId, List<ExchangeDtos.BatchPlaceOrderItem> items) {
        if (playerId == null || items == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION", "playerId and items are required");
        }
        List<ExchangeDtos.BatchPlaceItemResult> results = new ArrayList<>(items.size());
        for (int i = 0; i < items.size(); i++) {
            ExchangeDtos.BatchPlaceOrderItem item = items.get(i);
            if (item == null || item.order() == null) {
                results.add(new ExchangeDtos.BatchPlaceItemResult(i, false, null,
                        "VALIDATION", "item and order are required"));
                continue;
            }
            try {
                PlaceOrderResult placed = placeOrder(playerId, item.idempotencyKey(), item.order());
                results.add(new ExchangeDtos.BatchPlaceItemResult(i, true, placed.order(), null, null));
            } catch (ApiException e) {
                results.add(new ExchangeDtos.BatchPlaceItemResult(i, false, null, e.code(), e.getMessage()));
            } catch (RuntimeException e) {
                results.add(new ExchangeDtos.BatchPlaceItemResult(i, false, null,
                        "INTERNAL_ERROR", "order placement failed"));
            }
        }
        return results;
    }

    public List<ExchangeDtos.BatchCancelItemResult> cancelOrdersBatch(UUID playerId, List<UUID> orderIds) {
        if (playerId == null || orderIds == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION", "playerId and orderIds are required");
        }
        List<ExchangeDtos.BatchCancelItemResult> results = new ArrayList<>(orderIds.size());
        for (UUID orderId : orderIds) {
            try {
                ExchangeDtos.OrderResponse cancelled = cancelOrder(playerId, orderId);
                results.add(new ExchangeDtos.BatchCancelItemResult(orderId, true, cancelled, null, null));
            } catch (ApiException e) {
                results.add(new ExchangeDtos.BatchCancelItemResult(orderId, false, null, e.code(), e.getMessage()));
            } catch (RuntimeException e) {
                results.add(new ExchangeDtos.BatchCancelItemResult(orderId, false, null,
                        "INTERNAL_ERROR", "order cancellation failed"));
            }
        }
        return results;
    }

    public List<ExchangeDtos.OrderResponse> listOpenOrders(UUID playerId) {
        if (playerId == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION", "playerId is required");
        }
        return orderRepository.findOpenByPlayer(playerId).stream().map(this::toOrderResponse).toList();
    }

    public List<ExchangeDtos.OrderResponse> listOrders(UUID playerId, String status, String ticker, int page, int size) {
        OrderStatus st = parseStatusFilter(status);
        int safeSize = Math.min(Math.max(size, 1), 100);
        // Cap page + long offset: prevents int overflow of page*size.
        // (Keyset pagination is future work, out of scope.)
        int safePage = Math.min(Math.max(page, 0), 1_000_000);
        long offset = (long) safePage * safeSize;
        return orderRepository.findByPlayer(playerId, st, ticker, safeSize, offset)
                .stream().map(this::toOrderResponse).toList();
    }

    public ExchangeDtos.PortfolioResponse getPortfolio(UUID playerId, String displayName) {
        return readOnlyTx().execute(status -> {
            Account account = accountRepository.findByPlayerId(playerId)
                    .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ACCOUNT_NOT_FOUND", "Account not found"));
            List<ExchangeDtos.PositionResponse> positions = positionRepository.findByPlayerId(playerId).stream()
                    .map(p -> new ExchangeDtos.PositionResponse(p.ticker(), p.quantity(), p.reservedQuantity(), p.avgPriceMinor()))
                    .toList();
            return new ExchangeDtos.PortfolioResponse(playerId, displayName, account.balanceMinor(), account.reservedMinor(), positions);
        });
    }

    public ExchangeDtos.OrderBookResponse getOrderBook(String ticker, int depth) {
        int safeDepth = Math.min(Math.max(depth, 1), 100);
        return readOnlyTx().execute(status -> {
            Instrument instrument = instrumentRepository.findByTicker(ticker)
                    .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "UNKNOWN_TICKER", "Unknown ticker: " + ticker));
            List<ExchangeDtos.LevelResponse> bids = toLevels(orderRepository.aggregateLevels(ticker, OrderSide.BUY, safeDepth));
            List<ExchangeDtos.LevelResponse> asks = toLevels(orderRepository.aggregateLevels(ticker, OrderSide.SELL, safeDepth));
            return new ExchangeDtos.OrderBookResponse(ticker, instrument.lastPriceMinor(), bids, asks, Instant.now());
        });
    }

    public List<ExchangeDtos.TradeResponse> listTrades(String ticker, UUID playerId, boolean mine, int page, int size) {
        int safeSize = Math.min(Math.max(size, 1), 100);
        // Cap page + long offset: prevents int overflow of page*size.
        // (Keyset pagination is future work, out of scope.)
        int safePage = Math.min(Math.max(page, 0), 1_000_000);
        long offset = (long) safePage * safeSize;
        List<Trade> trades;
        if (mine) {
            if (ticker != null && !ticker.isBlank()) {
                trades = tradeRepository.findByTickerAndPlayerId(ticker, playerId, safeSize, offset);
            } else {
                trades = tradeRepository.findByPlayerId(playerId, safeSize, offset);
            }
        } else {
            trades = tradeRepository.findByTicker(ticker, safeSize, offset);
        }
        return trades.stream().map(this::toTradeResponse).toList();
    }

    public List<ExchangeDtos.InstrumentResponse> listInstruments() {
        return instrumentRepository.findAll().stream().map(this::toInstrumentResponse).toList();
    }

    public ExchangeDtos.InstrumentPageResponse listInstrumentsPage(int page, int size) {
        int safeSize = Math.min(Math.max(size, 1), 100);
        int safePage = Math.min(Math.max(page, 0), 1_000_000);
        long total = instrumentRepository.count();
        List<ExchangeDtos.InstrumentResponse> items = instrumentRepository.findPage(safePage, safeSize)
                .stream()
                .map(this::toInstrumentResponse)
                .toList();
        int totalPages = total == 0 ? 0 : (int) Math.ceil((double) total / safeSize);
        return new ExchangeDtos.InstrumentPageResponse(items, safePage, safeSize, total, totalPages);
    }

    public List<ExchangeDtos.QuoteResponse> listQuotes() {
        return instrumentRepository.findAll().stream()
                .map(i -> new ExchangeDtos.QuoteResponse(i.ticker(), i.lastPriceMinor()))
                .toList();
    }

    public List<ExchangeDtos.PortfolioReconcileEntry> reconcilePortfolios() {
        return readOnlyTx().execute(status -> {
            List<ExchangeDtos.PortfolioReconcileEntry> entries = new ArrayList<>();
            int pageSize = 500;
            for (int offset = 0; ; offset += pageSize) {
                var page = accountRepository.findReconcilePage(pageSize, offset);
                List<UUID> playerIds = page.stream()
                        .filter(row -> row.displayName() != null && row.kind() != null)
                        .map(AccountRepository.ReconcileRow::playerId)
                        .toList();
                Map<UUID, List<ExchangeDtos.PositionResponse>> positionsByPlayer = positionRepository
                        .findNonZeroByPlayerIds(playerIds)
                        .stream()
                        .collect(Collectors.groupingBy(
                                Position::playerId,
                                Collectors.mapping(
                                        p -> new ExchangeDtos.PositionResponse(
                                                p.ticker(), p.quantity(), p.reservedQuantity(), p.avgPriceMinor()),
                                        Collectors.toList()
                                )
                        ));

                for (var row : page) {
                    if (row.displayName() == null || row.kind() == null) {
                        log.warn("reconcile: account {} has no player row, skipping", row.playerId());
                        continue;
                    }
                    entries.add(new ExchangeDtos.PortfolioReconcileEntry(
                            row.playerId(), row.displayName(), row.kind(),
                            row.balanceMinor(), row.reservedMinor(),
                            positionsByPlayer.getOrDefault(row.playerId(), List.of())
                    ));
                }
                if (page.size() < pageSize) {
                    break;
                }
            }
            return entries;
        });
    }

    public ExchangeDtos.InstrumentResponse getInstrument(String ticker) {
        Instrument instrument = instrumentRepository.findByTicker(ticker)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "UNKNOWN_TICKER", "Unknown ticker: " + ticker));
        return toInstrumentResponse(instrument);
    }

    private PlaceOrderResult placeOrderTx(UUID playerId, String idempotencyKey, String requestHash, ExchangeDtos.PlaceOrderRequest request, BroadcastBuffer broadcasts) {
        PlaceOrderResult earlyReplay = replayIfPresent(playerId, idempotencyKey, requestHash);
        if (earlyReplay != null) {
            return earlyReplay;
        }

        Instrument instrument = instrumentRepository.findByTickerForUpdate(request.ticker())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "UNKNOWN_TICKER", "Unknown ticker: " + request.ticker()));
        if (instrument.status() != InstrumentStatus.TRADING) {
            throw new ApiException(HttpStatus.CONFLICT, "INSTRUMENT_DELISTED", "Instrument is delisted: " + request.ticker());
        }

        // Second рубеж: a concurrent tx may have committed while we waited for the
        // instrument row lock, after the pre-lock find above missed the key.
        PlaceOrderResult lockedReplay = replayIfPresent(playerId, idempotencyKey, requestHash);
        if (lockedReplay != null) {
            return lockedReplay;
        }

        Instant now = Instant.now();
        long seq = orderRepository.nextSeq(request.ticker());
        UUID orderId = UUID.randomUUID();
        Order order = new Order(orderId, playerId, request.ticker(), request.side(), request.type(),
                request.quantity(), request.priceMinor(), 0L, OrderStatus.OPEN, seq, now, now, null);

        // Idempotency gate: order row first (FK from idempotency_keys.order_id), then the
        // key row immediately — BEFORE any reserve/match side effects. A concurrent
        // duplicate blocks/fails on the PK and its whole tx rolls back; it then resolves
        // to this order as a replay in placeOrder. Never swallow a duplicate after effects.
        orderRepository.insert(order);
        insertIdempotency(playerId, idempotencyKey, requestHash, orderId, now);

        // Reserve funds/shares. For MARKET BUY compute reserve from book.
        long buyReservedMinor = 0L;
        if (request.side() == OrderSide.BUY) {
            buyReservedMinor = computeBuyReserve(playerId, request, instrument.ticker());
            if (buyReservedMinor > 0) {
                reserveBuyFunds(playerId, buyReservedMinor);
            }
        } else {
            reserveSellShares(playerId, request.ticker(), request.quantity());
        }

        // Order + idempotency key already persisted above (OPEN). Matching may update
        // the row to FILLED/CANCELLED/REJECTED.
        if (request.type() == OrderType.MARKET) {
            // If no opposite liquidity at all -> REJECTED, no fills.
            List<Order> opposite = loadOppositeBook(request.ticker(), request.side(), playerId, request.quantity());
            if (opposite.isEmpty()) {
                if (buyReservedMinor > 0) {
                    releaseBuyFunds(playerId, buyReservedMinor);
                    buyReservedMinor = 0L;
                }
                if (request.side() == OrderSide.SELL) {
                    releaseSellShares(playerId, request.ticker(), request.quantity());
                }
                order = new Order(orderId, playerId, request.ticker(), request.side(), request.type(),
                        request.quantity(), null, 0L, OrderStatus.REJECTED, seq, now, now, "MARKET_NO_LIQUIDITY");
                orderRepository.updateStatusAndReason(orderId, OrderStatus.REJECTED, "MARKET_NO_LIQUIDITY", now);
                insertOrderEvent(order, "OrderRejected", "MARKET_NO_LIQUIDITY", now);
                return new PlaceOrderResult(toOrderResponse(order), false);
            }
        }

        insertOrderEvent(order, "OrderPlaced", null, now);

        MatchOutcome outcome = matchOrder(order, buyReservedMinor, now, broadcasts);
        Order finalOrder = outcome.order();

        // For MARKET BUY, release any unused reserved funds (e.g. remainder / self-skip leftovers).
        // For LIMIT BUY, keep reserve for the remaining resting quantity; release only when no longer open.
        if (request.side() == OrderSide.BUY && outcome.unusedBuyReserveMinor() > 0) {
            boolean restingLimit = request.type() == OrderType.LIMIT
                    && (finalOrder.status() == OrderStatus.OPEN || finalOrder.status() == OrderStatus.PARTIALLY_FILLED);
            if (!restingLimit) {
                releaseBuyFunds(playerId, outcome.unusedBuyReserveMinor());
            }
        }
        // For MARKET SELL, if remainder was cancelled release remaining reserved shares.
        if (request.side() == OrderSide.SELL && request.type() == OrderType.MARKET && finalOrder.remainingQuantity() > 0
                && (finalOrder.status() == OrderStatus.CANCELLED || finalOrder.status() == OrderStatus.REJECTED)) {
            releaseSellShares(playerId, request.ticker(), finalOrder.remainingQuantity());
        }

        return new PlaceOrderResult(toOrderResponse(finalOrder), false);
    }

    private MatchOutcome matchOrder(Order aggressor, long buyReservedMinor, Instant now, BroadcastBuffer broadcasts) {
        Order current = aggressor;
        long unusedBuyReserve = buyReservedMinor;
        List<Order> opposite = loadOppositeBook(current.ticker(), current.side(), current.playerId(), current.remainingQuantity());
        boolean isBuy = current.side() == OrderSide.BUY;
        long limitPrice = current.priceMinor() == null ? Long.MAX_VALUE : current.priceMinor();

        for (Order resting : opposite) {
            if (current.remainingQuantity() <= 0) break;
            if (resting.playerId().equals(current.playerId())) {
                // Self-trade prevention: skip own resting order.
                continue;
            }
            if (!crosses(current, resting)) {
                break; // book is price-sorted; no further matches possible
            }

            long fillQty = Math.min(current.remainingQuantity(), resting.remainingQuantity());
            Long execPriceObj = resting.priceMinor(); // execute at resting price
            if (execPriceObj == null) {
                throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "Resting order missing price");
            }
            long execPrice = execPriceObj;

            long buyerReservedRelease;
            if (isBuy) {
                if (current.type() == OrderType.LIMIT) {
                    long perShareFee = computeFeeMinor(limitPrice, maxFeeBps());
                    buyerReservedRelease = Math.addExact(
                            Math.multiplyExact(fillQty, limitPrice),
                            Math.multiplyExact(fillQty, perShareFee));
                } else {
                    long perShareFee = computeFeeMinor(execPrice, takerFeeBps);
                    buyerReservedRelease = Math.addExact(
                            Math.multiplyExact(fillQty, execPrice),
                            Math.multiplyExact(fillQty, perShareFee));
                }
                if (unusedBuyReserve < buyerReservedRelease) {
                    // Should not happen for LIMIT (we reserved exact). For MARKET we reserved exact sum; guard anyway.
                    throw new ApiException(HttpStatus.CONFLICT, "INSUFFICIENT_FUNDS", "Insufficient reserved funds for fill");
                }
                unusedBuyReserve -= buyerReservedRelease;
            } else {
                // SELL aggressor: buyer is resting side. Resting buy reserved release depends on resting order type.
                if (resting.type() == OrderType.LIMIT) {
                    long perShareFee = computeFeeMinor(resting.priceMinor(), maxFeeBps());
                    buyerReservedRelease = Math.addExact(
                            Math.multiplyExact(fillQty, resting.priceMinor()),
                            Math.multiplyExact(fillQty, perShareFee));
                } else {
                    long perShareFee = computeFeeMinor(execPrice, takerFeeBps);
                    buyerReservedRelease = Math.addExact(
                            Math.multiplyExact(fillQty, execPrice),
                            Math.multiplyExact(fillQty, perShareFee));
                }
            }

            UUID buyerId = isBuy ? current.playerId() : resting.playerId();
            UUID sellerId = isBuy ? resting.playerId() : current.playerId();
            UUID buyOrderId = isBuy ? current.id() : resting.id();
            UUID sellOrderId = isBuy ? resting.id() : current.id();
            int buyerFeeBps = isBuy ? takerFeeBps : makerFeeBps;
            int sellerFeeBps = isBuy ? makerFeeBps : takerFeeBps;

            // Apply balances/positions (including exchange fees).
            applyTrade(current.ticker(), buyerId, sellerId, fillQty, execPrice, buyerReservedRelease,
                    buyerFeeBps, sellerFeeBps, isBuy, now);

            // Persist trade.
            long tradeSeq = tradeRepository.nextSequence(current.ticker());
            Trade trade = new Trade(UUID.randomUUID(), current.ticker(), tradeSeq, execPrice, fillQty,
                    buyerId, sellerId, buyOrderId, sellOrderId, TradeKind.MATCH, now);
            tradeRepository.insert(trade);
            insertTradeEvent(trade, now);
            broadcasts.addTrade(trade.ticker(), toTradeResponse(trade));

            // Update orders.
            current = withFill(current, fillQty, now);
            Order updatedResting = withFill(resting, fillQty, now);
            orderRepository.updateAfterFill(current.id(), current.filledQuantity(), current.status(), now);
            orderRepository.updateAfterFill(updatedResting.id(), updatedResting.filledQuantity(), updatedResting.status(), now);
            if (!updatedResting.isOpen()) {
                insertOrderEvent(updatedResting, "OrderFilled", null, now);
            } else {
                insertOrderEvent(updatedResting, "OrderPartiallyFilled", null, now);
            }
        }

        // Post-match status handling.
        if (current.type() == OrderType.MARKET && current.remainingQuantity() > 0) {
            OrderStatus finalStatus = current.filledQuantity() > 0 ? OrderStatus.CANCELLED : OrderStatus.REJECTED;
            // If no fills at all and we got here, it means only self-orders existed; treat as REJECTED.
            if (current.filledQuantity() == 0) finalStatus = OrderStatus.REJECTED;
            else finalStatus = OrderStatus.CANCELLED;
            current = new Order(current.id(), current.playerId(), current.ticker(), current.side(), current.type(),
                    current.quantity(), current.priceMinor(), current.filledQuantity(), finalStatus,
                    current.seq(), current.createdAt(), now, "MARKET_REMAINDER");
            orderRepository.updateStatusAndReason(current.id(), finalStatus, "MARKET_REMAINDER", now);
            insertOrderEvent(current, finalStatus == OrderStatus.REJECTED ? "OrderRejected" : "OrderCancelled", "MARKET_REMAINDER", now);
        } else if (current.remainingQuantity() == 0) {
            insertOrderEvent(current, "OrderFilled", null, now);
        } else if (current.filledQuantity() > 0) {
            // Partially filled LIMIT aggressor remains OPEN/PARTIALLY_FILLED.
            // Emit OrderPartiallyFilled once post-match, mirroring the resting
            // side's per-fill emission (MARKET remainders handled above).
            if (current.status() == OrderStatus.OPEN || current.status() == OrderStatus.PARTIALLY_FILLED) {
                insertOrderEvent(current, "OrderPartiallyFilled", null, now);
            }
        }

        // Snapshot data is computed inside the tx; only the sending is deferred.
        broadcasts.addOrderBook(current.ticker(), getOrderBookInternal(current.ticker(), 10));

        return new MatchOutcome(current, unusedBuyReserve);
    }

    private boolean crosses(Order aggressor, Order resting) {
        if (aggressor.type() == OrderType.MARKET) return true;
        if (aggressor.priceMinor() == null || resting.priceMinor() == null) return false;
        if (aggressor.side() == OrderSide.BUY) {
            return aggressor.priceMinor() >= resting.priceMinor();
        }
        return aggressor.priceMinor() <= resting.priceMinor();
    }

    private Order withFill(Order order, long fillQty, Instant now) {
        long filled = order.filledQuantity() + fillQty;
        OrderStatus status = filled >= order.quantity() ? OrderStatus.FILLED : OrderStatus.PARTIALLY_FILLED;
        return new Order(order.id(), order.playerId(), order.ticker(), order.side(), order.type(),
                order.quantity(), order.priceMinor(), filled, status, order.seq(), order.createdAt(), now,
                order.statusReason());
    }

    private List<Order> loadOppositeBook(String ticker, OrderSide aggressorSide, UUID aggressorPlayerId, long neededQty) {
        OrderSide opposite = aggressorSide == OrderSide.BUY ? OrderSide.SELL : OrderSide.BUY;
        return orderRepository.findOppositePrefixForUpdate(ticker, opposite, aggressorPlayerId, neededQty);
    }

    private long computeBuyReserve(UUID playerId, ExchangeDtos.PlaceOrderRequest request, String ticker) {
        if (request.side() != OrderSide.BUY) return 0L;
        if (request.type() == OrderType.LIMIT) {
            long notional = Math.multiplyExact(request.quantity(), request.priceMinor());
            // Per-share ceiling bound guarantees reserve covers any partial-fill split (even qty x 1-share fills).
            long feeReserve = Math.multiplyExact(request.quantity(), computeFeeMinor(request.priceMinor(), maxFeeBps()));
            return Math.addExact(notional, feeReserve);
        }
        // MARKET BUY: reserve based on available opposite liquidity (sum of qty*price + per-share taker fee).
        List<Order> asks = loadOppositeBook(ticker, OrderSide.BUY, playerId, request.quantity()); // opposite of BUY is SELL
        long remaining = request.quantity();
        long reserve = 0L;
        for (Order ask : asks) {
            if (remaining <= 0) break;
            if (ask.playerId().equals(playerId)) continue; // skip self
            if (ask.priceMinor() == null) continue;
            long fill = Math.min(remaining, ask.remainingQuantity());
            long levelCost = Math.multiplyExact(fill, ask.priceMinor());
            long levelFee = Math.multiplyExact(fill, computeFeeMinor(ask.priceMinor(), takerFeeBps));
            reserve = Math.addExact(reserve, Math.addExact(levelCost, levelFee));
            remaining -= fill;
        }
        if (reserve <= 0) {
            // No liquidity; no reserve needed, order will be rejected.
            return 0L;
        }
        // If book doesn't have enough visible liquidity, reserve for what exists; remainder will cancel.
        // Ensure player has this much.
        return reserve;
    }

    private int maxFeeBps() {
        return Math.max(makerFeeBps, takerFeeBps);
    }

    /**
     * Exact ceiling division: {@code ceil(costMinor * feeBps / 10_000)}.
     * Rounds in favor of the exchange to prevent dust-order fee evasion and uses BigInteger to avoid overflow.
     */
    static long computeFeeMinor(long costMinor, int feeBps) {
        if (costMinor <= 0 || feeBps <= 0) {
            return 0L;
        }
        BigInteger num = BigInteger.valueOf(costMinor).multiply(BigInteger.valueOf(feeBps));
        BigInteger[] divRem = num.divideAndRemainder(BigInteger.valueOf(10_000L));
        BigInteger fee = divRem[1].signum() > 0 ? divRem[0].add(BigInteger.ONE) : divRem[0];
        return fee.longValueExact();
    }

    private void reserveBuyFunds(UUID playerId, long amountMinor) {
        Account account = accountRepository.findByPlayerIdForUpdate(playerId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ACCOUNT_NOT_FOUND", "Account not found"));
        long available = account.availableMinor();
        if (available < amountMinor) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "INSUFFICIENT_FUNDS", "Not enough funds");
        }
        accountRepository.updateBalance(playerId, account.balanceMinor(), account.reservedMinor() + amountMinor);
    }

    private void releaseBuyFunds(UUID playerId, long amountMinor) {
        if (amountMinor <= 0) return;
        Account account = accountRepository.findByPlayerIdForUpdate(playerId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ACCOUNT_NOT_FOUND", "Account not found"));
        long newReserved = account.reservedMinor() - amountMinor;
        if (newReserved < 0) {
            throw new ApiException(HttpStatus.CONFLICT, "INVALID_RESERVE_RELEASE", "Reserved balance would become negative");
        }
        accountRepository.updateBalance(playerId, account.balanceMinor(), newReserved);
    }

    private void reserveSellShares(UUID playerId, String ticker, long quantity) {
        Position position = positionRepository.findForUpdate(playerId, ticker)
                .orElseThrow(() -> new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "INSUFFICIENT_SHARES", "Position not found"));
        long available = position.availableQuantity();
        if (available < quantity) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "INSUFFICIENT_SHARES", "Not enough shares");
        }
        positionRepository.upsert(position.withReservedQuantity(position.reservedQuantity() + quantity));
    }

    private void releaseSellShares(UUID playerId, String ticker, long quantity) {
        if (quantity <= 0) return;
        Position position = positionRepository.findForUpdate(playerId, ticker)
                .orElseThrow(() -> new ApiException(HttpStatus.CONFLICT, "INSUFFICIENT_SHARES", "Position not found"));
        long newReserved = position.reservedQuantity() - quantity;
        if (newReserved < 0) {
            throw new ApiException(HttpStatus.CONFLICT, "INVALID_RESERVE_RELEASE", "Reserved shares would become negative");
        }
        positionRepository.upsert(position.withReservedQuantity(newReserved));
    }

    private void applyTrade(String ticker, UUID buyerId, UUID sellerId, long quantity, long priceMinor,
                            long buyerReservedReleaseMinor, int buyerFeeBps, int sellerFeeBps,
                            boolean buyerIsTaker, Instant now) {
        if (buyerId.equals(sellerId)) {
            throw new ApiException(HttpStatus.CONFLICT, "SELF_TRADE", "Self-trade is not allowed");
        }
        long cost = Math.multiplyExact(quantity, priceMinor);
        long buyerFee = computeFeeMinor(cost, buyerFeeBps);
        long sellerFee = computeFeeMinor(cost, sellerFeeBps);
        long totalFee = Math.addExact(buyerFee, sellerFee);
        long totalBuyerDebit = Math.addExact(cost, buyerFee);
        long netSellerCredit = cost - sellerFee;
        if (netSellerCredit < 0) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "INVALID_FEE", "Seller fee exceeds trade notional");
        }

        UUID feeAccountId = totalFee > 0 ? memeEventService.ensureSystemPlayer(now) : null;

        // Unified lock order: accounts by playerId asc (buyer, seller, optional fee account).
        TreeSet<UUID> accountIds = new TreeSet<>();
        accountIds.add(buyerId);
        accountIds.add(sellerId);
        if (feeAccountId != null) {
            accountIds.add(feeAccountId);
        }
        Map<UUID, Account> lockedAccounts = new HashMap<>();
        for (UUID id : accountIds) {
            Account account = accountRepository.findByPlayerIdForUpdate(id)
                    .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ACCOUNT_NOT_FOUND", "Account not found: " + id));
            lockedAccounts.put(id, account);
        }
        Account buyer = lockedAccounts.get(buyerId);
        Account seller = lockedAccounts.get(sellerId);

        if (buyer.reservedMinor() < buyerReservedReleaseMinor || buyer.balanceMinor() < totalBuyerDebit) {
            throw new ApiException(HttpStatus.CONFLICT, "INSUFFICIENT_FUNDS", "Buyer has insufficient funds/reserve");
        }
        accountRepository.updateBalance(buyerId, buyer.balanceMinor() - totalBuyerDebit, buyer.reservedMinor() - buyerReservedReleaseMinor);
        accountRepository.updateBalance(sellerId, Math.addExact(seller.balanceMinor(), netSellerCredit), seller.reservedMinor());
        if (feeAccountId != null) {
            Account feeAccount = lockedAccounts.get(feeAccountId);
            accountRepository.updateBalance(feeAccountId, Math.addExact(feeAccount.balanceMinor(), totalFee), feeAccount.reservedMinor());
            if (buyerIsTaker) {
                takerFeesCollectedTotal.increment(buyerFee);
                makerFeesCollectedTotal.increment(sellerFee);
            } else {
                makerFeesCollectedTotal.increment(buyerFee);
                takerFeesCollectedTotal.increment(sellerFee);
            }
        }

        Position sellerPos;
        Position buyerPos;
        if (sellerId.compareTo(buyerId) < 0) {
            sellerPos = positionRepository.findForUpdate(sellerId, ticker)
                    .orElseThrow(() -> new ApiException(HttpStatus.CONFLICT, "INSUFFICIENT_SHARES", "Seller position not found"));
            buyerPos = positionRepository.findForUpdate(buyerId, ticker)
                    .orElse(new Position(buyerId, ticker, 0L, 0L, 0L));
        } else {
            buyerPos = positionRepository.findForUpdate(buyerId, ticker)
                    .orElse(new Position(buyerId, ticker, 0L, 0L, 0L));
            sellerPos = positionRepository.findForUpdate(sellerId, ticker)
                    .orElseThrow(() -> new ApiException(HttpStatus.CONFLICT, "INSUFFICIENT_SHARES", "Seller position not found"));
        }
        if (sellerPos.reservedQuantity() < quantity || sellerPos.quantity() < quantity) {
            throw new ApiException(HttpStatus.CONFLICT, "INSUFFICIENT_SHARES", "Seller has insufficient reserved shares");
        }
        positionRepository.upsert(new Position(
                sellerId, ticker,
                sellerPos.quantity() - quantity,
                sellerPos.reservedQuantity() - quantity,
                sellerPos.costAfterSelling(quantity)
        ));
        positionRepository.upsert(buyerPos.acquired(quantity, priceMinor));

        // Ignore dust/tiny trades (e.g. qty=1 wash trades) when updating the headline last price.
        if (quantity >= minLastPriceTradeQty) {
            instrumentRepository.updateLastPrice(ticker, priceMinor);
        }
    }

    private ExchangeDtos.OrderResponse cancelOrderTx(UUID playerId, UUID orderId, BroadcastBuffer broadcasts) {
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "Order not found: " + orderId));
        if (!order.playerId().equals(playerId)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "Order not found: " + orderId);
        }
        if (order.status() != OrderStatus.OPEN && order.status() != OrderStatus.PARTIALLY_FILLED) {
            throw new ApiException(HttpStatus.CONFLICT, "ORDER_NOT_CANCELLABLE", "Order cannot be cancelled in status " + order.status());
        }

        long remaining = order.remainingQuantity();
        if (remaining > 0) {
            if (order.side() == OrderSide.BUY) {
                // release remaining reserved for LIMIT BUY = remaining*limitPrice; for MARKET BUY reserve was per-cost but we release unused at end of place.
                // MARKET orders should not remain OPEN; but be safe.
                if (order.type() == OrderType.LIMIT && order.priceMinor() != null) {
                    long notional = Math.multiplyExact(remaining, order.priceMinor());
                    long feeReserve = Math.multiplyExact(remaining, computeFeeMinor(order.priceMinor(), maxFeeBps()));
                    releaseBuyFunds(playerId, Math.addExact(notional, feeReserve));
                }
            } else {
                releaseSellShares(playerId, order.ticker(), remaining);
            }
        }

        Instant now = Instant.now();
        orderRepository.updateStatusAndReason(orderId, OrderStatus.CANCELLED, "USER_CANCEL", now);
        Order cancelled = new Order(order.id(), order.playerId(), order.ticker(), order.side(), order.type(),
                order.quantity(), order.priceMinor(), order.filledQuantity(), OrderStatus.CANCELLED,
                order.seq(), order.createdAt(), now, "USER_CANCEL");
        insertOrderEvent(cancelled, "OrderCancelled", "USER_CANCEL", now);
        broadcasts.addOrderBook(order.ticker(), getOrderBookInternal(order.ticker(), 10));
        broadcasts.addOrderUpdate(order.playerId(), toOrderResponse(cancelled));
        return toOrderResponse(cancelled);
    }

    private void insertIdempotency(UUID playerId, String key, String requestHash, UUID orderId, Instant now) {
        // Deliberately no catch: a PK conflict here must roll back the whole tx
        // (order + any effects so far) and be resolved by the caller in placeOrder.
        idempotencyKeyRepository.insert(new IdempotencyKey(playerId, key, requestHash, orderId, now));
    }

    private PlaceOrderResult replayIfPresent(UUID playerId, String idempotencyKey, String requestHash) {
        var existing = idempotencyKeyRepository.find(playerId, idempotencyKey);
        if (existing.isEmpty()) {
            return null;
        }
        IdempotencyKey record = existing.get();
        if (!record.requestHash().equals(requestHash)) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "IDEMPOTENCY_KEY_REUSED", "Idempotency key was already used with a different request body");
        }
        Order order = orderRepository.findById(record.orderId())
                .orElseThrow(() -> new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "Idempotent order not found"));
        return new PlaceOrderResult(toOrderResponse(order), true);
    }

    private PlaceOrderResult resolveIdempotencyConflict(UUID playerId, String idempotencyKey, String requestHash, RuntimeException original) {
        // Fresh read outside the rolled-back tx: load the winner's committed key.
        var existing = idempotencyKeyRepository.find(playerId, idempotencyKey);
        if (existing.isEmpty()) {
            throw original;
        }
        IdempotencyKey record = existing.get();
        if (!record.requestHash().equals(requestHash)) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "IDEMPOTENCY_KEY_REUSED", "Idempotency key was already used with a different request body");
        }
        Order order = orderRepository.findById(record.orderId())
                .orElseThrow(() -> new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "Idempotent order not found"));
        return new PlaceOrderResult(toOrderResponse(order), true);
    }

    private void insertOrderEvent(Order order, String eventType, String reason, Instant now) {
        UUID eventId = UUID.randomUUID();
        var side = io.lolance.contracts.events.OrderSide.valueOf(order.side().name());
        var type = io.lolance.contracts.events.OrderType.valueOf(order.type().name());
        var status = io.lolance.contracts.events.OrderStatus.valueOf(order.status().name());
        io.lolance.contracts.events.MemexEvent event = switch (eventType) {
            case "OrderPlaced" -> new io.lolance.contracts.events.OrderPlaced(eventId, now, 1,
                    order.id(), order.playerId(), order.ticker(), side, type, order.quantity(),
                    order.priceMinor(), order.filledQuantity(), status, reason);
            case "OrderPartiallyFilled" -> new io.lolance.contracts.events.OrderPartiallyFilled(eventId, now, 1,
                    order.id(), order.playerId(), order.ticker(), side, type, order.quantity(),
                    order.priceMinor(), order.filledQuantity(), status, reason);
            case "OrderFilled" -> new io.lolance.contracts.events.OrderFilled(eventId, now, 1,
                    order.id(), order.playerId(), order.ticker(), side, type, order.quantity(),
                    order.priceMinor(), order.filledQuantity(), status, reason);
            case "OrderCancelled" -> new io.lolance.contracts.events.OrderCancelled(eventId, now, 1,
                    order.id(), order.playerId(), order.ticker(), side, type, order.quantity(),
                    order.priceMinor(), order.filledQuantity(), status, reason);
            case "OrderRejected" -> new io.lolance.contracts.events.OrderRejected(eventId, now, 1,
                    order.id(), order.playerId(), order.ticker(), side, type, order.quantity(),
                    order.priceMinor(), order.filledQuantity(), status, reason);
            default -> throw new IllegalArgumentException("Unknown order event type: " + eventType);
        };
        insertOutbox(TOPIC_ORDERS, order.ticker(), event, now);
    }

    private void insertTradeEvent(Trade trade, Instant now) {
        var kind = io.lolance.contracts.events.TradeExecuted.TradeKind.valueOf(trade.kind().name());
        var event = new io.lolance.contracts.events.TradeExecuted(
                UUID.randomUUID(), trade.executedAt(), 1, trade.id(), trade.sequence(), trade.ticker(),
                trade.priceMinor(), trade.quantity(), trade.buyerId(), trade.sellerId(),
                trade.buyOrderId(), trade.sellOrderId(), kind);
        insertOutbox(TOPIC_TRADES, trade.ticker(), event, now);
    }

    private void insertOutbox(String topic, String key, io.lolance.contracts.events.MemexEvent event, Instant now) {
        try {
            String json = objectMapper.writeValueAsString(event);
            String traceContext = traceContextPropagator.currentTraceparent();
            outboxRepository.insert(new OutboxMessage(event.eventId(), topic, key, event.eventType(), json,
                    traceContext, now, null, 0, now, null, null, 0, null));
        } catch (JacksonException e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "Failed to serialize outbox payload");
        }
    }

    private ExchangeDtos.OrderResponse toOrderResponse(Order order) {
        Long avgFill = null; // not tracked per order in schema; could be computed from trades, but keep null/simple for now
        return new ExchangeDtos.OrderResponse(
                order.id(), order.ticker(), order.side(), order.type(), order.quantity(),
                order.priceMinor(), order.filledQuantity(), avgFill, order.status(), order.statusReason(),
                order.createdAt(), order.updatedAt()
        );
    }

    private ExchangeDtos.TradeResponse toTradeResponse(Trade trade) {
        return new ExchangeDtos.TradeResponse(
                trade.id(), trade.ticker(), trade.sequence(), trade.priceMinor(), trade.quantity(),
                trade.buyerId(), trade.sellerId(), trade.kind(), trade.executedAt()
        );
    }

    private ExchangeDtos.InstrumentResponse toInstrumentResponse(Instrument instrument) {
        return new ExchangeDtos.InstrumentResponse(
                instrument.ticker(), instrument.memeId(), instrument.status().name(),
                instrument.lastPriceMinor(), instrument.totalShares(), instrument.listedAt(),
                instrument.initialPriceMinor()
        );
    }

    private ExchangeDtos.OrderBookResponse getOrderBookInternal(String ticker, int depth) {
        int safeDepth = Math.min(Math.max(depth, 1), 100);
        List<ExchangeDtos.LevelResponse> bids = toLevels(orderRepository.aggregateLevels(ticker, OrderSide.BUY, safeDepth));
        List<ExchangeDtos.LevelResponse> asks = toLevels(orderRepository.aggregateLevels(ticker, OrderSide.SELL, safeDepth));
        Instrument instrument = instrumentRepository.findByTicker(ticker)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "UNKNOWN_TICKER", "Unknown ticker: " + ticker));
        return new ExchangeDtos.OrderBookResponse(ticker, instrument.lastPriceMinor(), bids, asks, Instant.now());
    }

    private static List<ExchangeDtos.LevelResponse> toLevels(List<OrderRepository.Level> levels) {
        if (levels == null) {
            return List.of();
        }
        return levels.stream()
                .map(l -> new ExchangeDtos.LevelResponse(l.priceMinor(), l.quantity()))
                .toList();
    }

    private OrderStatus parseStatusFilter(String status) {
        if (status == null || status.isBlank() || status.equalsIgnoreCase("ALL")) return null;
        try {
            return OrderStatus.valueOf(status.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION", "Unknown order status: " + status);
        }
    }

    private String hashRequest(ExchangeDtos.PlaceOrderRequest request) {
        try {
            Map<String, Object> canonicalMap = new LinkedHashMap<>();
            canonicalMap.put("ticker", request.ticker());
            canonicalMap.put("side", request.side().name());
            canonicalMap.put("type", request.type().name());
            canonicalMap.put("quantity", request.quantity());
            canonicalMap.put("priceMinor", request.priceMinor() == null ? "" : String.valueOf(request.priceMinor()));
            String canonical = objectMapper.writeValueAsString(canonicalMap);
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (JacksonException | NoSuchAlgorithmException e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "Failed to hash request");
        }
    }

    /** Per-call read-only template (shared {@code tx} must stay writable for trades). */
    private TransactionTemplate readOnlyTx() {
        TransactionTemplate template = new TransactionTemplate(tx.getTransactionManager());
        template.setReadOnly(true);
        return template;
    }

    /**
     * Retries the whole transaction attempt up to 3 times on deadlock
     * (40P01) / serialization failure (40001), classified by SQLState anywhere
     * in the cause chain. Integrity violations (e.g. 23505) are not retried.
     */
    static <T> T executeWithDeadlockRetry(Supplier<T> attempt) {
        RuntimeException last = null;
        for (int i = 1; i <= 3; i++) {
            try {
                return attempt.get();
            } catch (RuntimeException e) {
                last = e;
                if (i == 3 || !isRetryableDeadlock(e)) {
                    throw e;
                }
                try {
                    Thread.sleep(ThreadLocalRandom.current().nextLong(10, 41));
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
            }
        }
        throw last;
    }

    static boolean isRetryableDeadlock(Throwable e) {
        for (Throwable cur = e; cur != null; cur = cur.getCause()) {
            if (cur instanceof DataIntegrityViolationException) {
                // Unique/FK violations (23505 etc.) are permanent for this request —
                // but a cause below could still carry deadlock state; keep walking
                // only via SQLException states, DataIntegrityViolation itself is 23xxx.
                continue;
            }
            if (cur instanceof SQLException se) {
                String state = se.getSQLState();
                if ("40001".equals(state) || "40P01".equals(state)) {
                    return true;
                }
            }
            if (cur instanceof org.jooq.exception.DataAccessException dae) {
                String state = null;
                try {
                    state = dae.sqlState();
                } catch (RuntimeException ignored) {
                    // fall through to cause walk
                }
                if ("40001".equals(state) || "40P01".equals(state)) {
                    return true;
                }
            }
            if (cur.getCause() == cur) {
                break;
            }
        }
        return false;
    }

    public record PlaceOrderResult(ExchangeDtos.OrderResponse order, boolean replayed) {}

    private record MatchOutcome(Order order, long unusedBuyReserveMinor) {}

    /**
     * Per-transaction broadcast collector: payloads (including order-book
     * snapshots) are computed inside the tx, but nothing is sent until the
     * caller flushes after {@code tx.execute} has committed. On rollback the
     * buffer is simply dropped, so no phantom broadcasts escape. Explicitly
     * threaded through place/cancel/match — no ThreadLocal, no leak risk.
     * Package-private so tests can exercise the collector/flush seam directly.
     */
    static final class BroadcastBuffer {
        private final List<java.util.function.Consumer<TradeBroadcastPublisher>> pending = new ArrayList<>();

        void addTrade(String ticker, ExchangeDtos.TradeResponse trade) {
            pending.add(publisher -> publisher.publishTrade(ticker, trade));
        }

        void addOrderBook(String ticker, ExchangeDtos.OrderBookResponse orderBook) {
            pending.add(publisher -> publisher.publishOrderBook(ticker, orderBook));
        }

        void addOrderUpdate(UUID playerId, ExchangeDtos.OrderResponse order) {
            pending.add(publisher -> publisher.publishOrderUpdate(playerId, order));
        }

        int size() {
            return pending.size();
        }

        /** Sends every collected broadcast in collection order; one failing send never blocks the rest. */
        void flushTo(TradeBroadcastPublisher publisher) {
            for (var action : pending) {
                try {
                    action.accept(publisher);
                } catch (RuntimeException e) {
                    log.warn("Deferred WebSocket broadcast failed (tx already committed): {}", e.getMessage());
                }
            }
            pending.clear();
        }
    }
}
