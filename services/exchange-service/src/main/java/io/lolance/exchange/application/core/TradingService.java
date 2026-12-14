package io.lolance.exchange.application.core;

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
import io.lolance.exchange.infrastructure.websocket.OrderBookWebSocketHandler;
import io.lolance.exchange.infrastructure.websocket.TradeBroadcastPublisher;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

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
    private final Counter idempotentReplaysTotal;
    private final ConcurrentHashMap<String, ReentrantLock> tickerLocks = new ConcurrentHashMap<>();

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
                          MeterRegistry meterRegistry) {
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
        this.idempotentReplaysTotal = Counter.builder("exchange_idempotent_replays_total")
                .description("Total idempotent order placement replays")
                .register(meterRegistry);
    }

    public PlaceOrderResult placeOrder(UUID playerId, String idempotencyKey, ExchangeDtos.PlaceOrderRequest request) {
        if (idempotencyKey == null || idempotencyKey.isBlank() || idempotencyKey.length() > 64) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION", "Idempotency-Key header is required (1-64 chars)");
        }
        String ticker = request.ticker();
        String requestHash = hashRequest(request);
        ReentrantLock lock = tickerLocks.computeIfAbsent(ticker, k -> new ReentrantLock());
        Timer.Sample sample = Timer.start(meterRegistry);
        String result = "error";
        lock.lock();
        try {
            PlaceOrderResult placed = tx.execute(status -> placeOrderTx(playerId, idempotencyKey, requestHash, request));
            result = placed.replayed() ? "idempotent_replay" : "accepted";
            if (placed.replayed()) {
                idempotentReplaysTotal.increment();
            }
            return placed;
        } catch (ApiException e) {
            result = e.status().is4xxClientError() ? "rejected_4xx" : "error";
            throw e;
        } catch (RuntimeException e) {
            result = "error";
            throw e;
        } finally {
            lock.unlock();
            sample.stop(Timer.builder("exchange_match_duration_seconds")
                    .description("Order placement/matching latency")
                    .tag("ticker", ticker)
                    .register(meterRegistry));
            meterRegistry.counter("exchange_orders_total",
                    "type", request.type().name(),
                    "side", request.side().name(),
                    "result", result).increment();
        }
    }

    public ExchangeDtos.OrderResponse cancelOrder(UUID playerId, UUID orderId) {
        // We need ticker lock; load order first to know ticker.
        Order existing = orderRepository.findById(orderId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "Order not found: " + orderId));
        if (!existing.playerId().equals(playerId)) {
            // hide existence? spec says 404/409; better 404
            throw new ApiException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "Order not found: " + orderId);
        }
        ReentrantLock lock = tickerLocks.computeIfAbsent(existing.ticker(), k -> new ReentrantLock());
        lock.lock();
        try {
            return tx.execute(status -> cancelOrderTx(playerId, orderId));
        } finally {
            lock.unlock();
        }
    }

    public ExchangeDtos.OrderResponse getOrder(UUID playerId, UUID orderId) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "Order not found: " + orderId));
        if (!order.playerId().equals(playerId)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "Order not found: " + orderId);
        }
        return toOrderResponse(order);
    }

    public List<ExchangeDtos.OrderResponse> listOrders(UUID playerId, String status, String ticker, int page, int size) {
        OrderStatus st = parseStatusFilter(status);
        int safeSize = Math.min(Math.max(size, 1), 100);
        int safePage = Math.max(page, 0);
        return orderRepository.findByPlayer(playerId, st, ticker, safeSize, safePage * safeSize)
                .stream().map(this::toOrderResponse).toList();
    }

    public ExchangeDtos.PortfolioResponse getPortfolio(UUID playerId, String displayName) {
        Account account = accountRepository.findByPlayerId(playerId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ACCOUNT_NOT_FOUND", "Account not found"));
        List<ExchangeDtos.PositionResponse> positions = positionRepository.findByPlayerId(playerId).stream()
                .map(p -> new ExchangeDtos.PositionResponse(p.ticker(), p.quantity(), p.reservedQuantity(), p.avgPriceMinor()))
                .toList();
        return new ExchangeDtos.PortfolioResponse(playerId, displayName, account.balanceMinor(), account.reservedMinor(), positions);
    }

    public ExchangeDtos.OrderBookResponse getOrderBook(String ticker, int depth) {
        Instrument instrument = instrumentRepository.findByTicker(ticker)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "UNKNOWN_TICKER", "Unknown ticker: " + ticker));
        int safeDepth = Math.min(Math.max(depth, 1), 100);
        List<ExchangeDtos.LevelResponse> bids = aggregateLevels(orderRepository.findOpenByTicker(ticker, OrderSide.BUY, 500), true, safeDepth);
        List<ExchangeDtos.LevelResponse> asks = aggregateLevels(orderRepository.findOpenByTicker(ticker, OrderSide.SELL, 500), false, safeDepth);
        return new ExchangeDtos.OrderBookResponse(ticker, instrument.lastPriceMinor(), bids, asks, Instant.now());
    }

    public List<ExchangeDtos.TradeResponse> listTrades(String ticker, UUID playerId, boolean mine, int page, int size) {
        int safeSize = Math.min(Math.max(size, 1), 100);
        int safePage = Math.max(page, 0);
        int offset = safePage * safeSize;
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

    public List<ExchangeDtos.QuoteResponse> listQuotes() {
        return instrumentRepository.findAll().stream()
                .map(i -> new ExchangeDtos.QuoteResponse(i.ticker(), i.lastPriceMinor()))
                .toList();
    }

    public List<ExchangeDtos.PortfolioReconcileEntry> reconcilePortfolios() {
        List<ExchangeDtos.PortfolioReconcileEntry> entries = new ArrayList<>();
        for (var account : accountRepository.findAll()) {
            var player = playerRepository.findById(account.playerId())
                    .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "PLAYER_NOT_FOUND", "Player not found"));
            entries.add(new ExchangeDtos.PortfolioReconcileEntry(
                    player.id(), player.displayName(), player.kind().name(),
                    account.balanceMinor(), account.reservedMinor()
            ));
        }
        return entries;
    }

    public ExchangeDtos.InstrumentResponse getInstrument(String ticker) {
        Instrument instrument = instrumentRepository.findByTicker(ticker)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "UNKNOWN_TICKER", "Unknown ticker: " + ticker));
        return toInstrumentResponse(instrument);
    }

    private PlaceOrderResult placeOrderTx(UUID playerId, String idempotencyKey, String requestHash, ExchangeDtos.PlaceOrderRequest request) {
        var existing = idempotencyKeyRepository.find(playerId, idempotencyKey);
        if (existing.isPresent()) {
            IdempotencyKey record = existing.get();
            if (!record.requestHash().equals(requestHash)) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "IDEMPOTENCY_KEY_REUSED", "Idempotency key was already used with a different request body");
            }
            Order order = orderRepository.findById(record.orderId())
                    .orElseThrow(() -> new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "Idempotent order not found"));
            return new PlaceOrderResult(toOrderResponse(order), true);
        }

        Instrument instrument = instrumentRepository.findByTickerForUpdate(request.ticker())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "UNKNOWN_TICKER", "Unknown ticker: " + request.ticker()));
        if (instrument.status() != InstrumentStatus.TRADING) {
            throw new ApiException(HttpStatus.CONFLICT, "INSTRUMENT_DELISTED", "Instrument is delisted: " + request.ticker());
        }

        Instant now = Instant.now();
        long seq = orderRepository.nextSeq(request.ticker());
        UUID orderId = UUID.randomUUID();
        Order order = new Order(orderId, playerId, request.ticker(), request.side(), request.type(),
                request.quantity(), request.priceMinor(), 0L, OrderStatus.OPEN, seq, now, now);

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

        // Persist the order (initially OPEN; may become REJECTED/FILLED/CANCELLED during matching).
        if (request.type() == OrderType.MARKET) {
            // If no opposite liquidity at all -> REJECTED, no fills.
            List<Order> opposite = loadOppositeBook(request.ticker(), request.side());
            if (opposite.isEmpty()) {
                if (buyReservedMinor > 0) {
                    releaseBuyFunds(playerId, buyReservedMinor);
                    buyReservedMinor = 0L;
                }
                if (request.side() == OrderSide.SELL) {
                    releaseSellShares(playerId, request.ticker(), request.quantity());
                }
                order = new Order(orderId, playerId, request.ticker(), request.side(), request.type(),
                        request.quantity(), null, 0L, OrderStatus.REJECTED, seq, now, now);
                orderRepository.insert(order);
                insertIdempotency(playerId, idempotencyKey, requestHash, orderId, now);
                insertOrderEvent(order, "OrderRejected", "MARKET_NO_LIQUIDITY", now);
                return new PlaceOrderResult(toOrderResponse(order), false);
            }
        }

        orderRepository.insert(order);
        insertOrderEvent(order, "OrderPlaced", null, now);

        MatchOutcome outcome = matchOrder(order, buyReservedMinor, now);
        Order finalOrder = outcome.order();
        insertIdempotency(playerId, idempotencyKey, requestHash, orderId, now);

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

    private MatchOutcome matchOrder(Order aggressor, long buyReservedMinor, Instant now) {
        Order current = aggressor;
        long unusedBuyReserve = buyReservedMinor;
        List<Order> opposite = loadOppositeBook(current.ticker(), current.side());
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
                buyerReservedRelease = (current.type() == OrderType.LIMIT) ? Math.multiplyExact(fillQty, limitPrice) : Math.multiplyExact(fillQty, execPrice);
                if (unusedBuyReserve < buyerReservedRelease) {
                    // Should not happen for LIMIT (we reserved exact). For MARKET we reserved exact sum; guard anyway.
                    throw new ApiException(HttpStatus.CONFLICT, "INSUFFICIENT_FUNDS", "Insufficient reserved funds for fill");
                }
                unusedBuyReserve -= buyerReservedRelease;
            } else {
                // SELL aggressor: buyer is resting side. Resting buy reserved release depends on resting order type.
                buyerReservedRelease = (resting.type() == OrderType.LIMIT)
                        ? Math.multiplyExact(fillQty, resting.priceMinor())
                        : Math.multiplyExact(fillQty, execPrice);
            }

            UUID buyerId = isBuy ? current.playerId() : resting.playerId();
            UUID sellerId = isBuy ? resting.playerId() : current.playerId();
            UUID buyOrderId = isBuy ? current.id() : resting.id();
            UUID sellOrderId = isBuy ? resting.id() : current.id();

            // Apply balances/positions.
            applyTrade(current.ticker(), buyerId, sellerId, fillQty, execPrice, buyerReservedRelease);

            // Persist trade.
            long tradeSeq = tradeRepository.nextSequence(current.ticker());
            Trade trade = new Trade(UUID.randomUUID(), current.ticker(), tradeSeq, execPrice, fillQty,
                    buyerId, sellerId, buyOrderId, sellOrderId, TradeKind.MATCH, now);
            tradeRepository.insert(trade);
            insertTradeEvent(trade, now);
            broadcast.publishTrade(trade.ticker(), toTradeResponse(trade));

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
                    current.seq(), current.createdAt(), now);
            orderRepository.updateStatus(current.id(), finalStatus, now);
            insertOrderEvent(current, finalStatus == OrderStatus.REJECTED ? "OrderRejected" : "OrderCancelled", "MARKET_REMAINDER", now);
        } else if (current.remainingQuantity() == 0) {
            insertOrderEvent(current, "OrderFilled", null, now);
        } else if (current.filledQuantity() > 0) {
            // partially filled LIMIT remains OPEN/PARTIALLY_FILLED (already set)
            // event already implied by place; no extra needed
        }

        broadcast.publishOrderBook(current.ticker(), getOrderBookInternal(current.ticker(), 10));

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
                order.quantity(), order.priceMinor(), filled, status, order.seq(), order.createdAt(), now);
    }

    private List<Order> loadOppositeBook(String ticker, OrderSide aggressorSide) {
        OrderSide opposite = aggressorSide == OrderSide.BUY ? OrderSide.SELL : OrderSide.BUY;
        return orderRepository.findOpenByTickerAndSideForUpdate(ticker, opposite);
    }

    private long computeBuyReserve(UUID playerId, ExchangeDtos.PlaceOrderRequest request, String ticker) {
        if (request.side() != OrderSide.BUY) return 0L;
        if (request.type() == OrderType.LIMIT) {
            return Math.multiplyExact(request.quantity(), request.priceMinor());
        }
        // MARKET BUY: reserve based on available opposite liquidity (sum of qty*price for needed qty).
        List<Order> asks = loadOppositeBook(ticker, OrderSide.BUY); // opposite of BUY is SELL
        long remaining = request.quantity();
        long reserve = 0L;
        for (Order ask : asks) {
            if (remaining <= 0) break;
            if (ask.playerId().equals(playerId)) continue; // skip self
            if (ask.priceMinor() == null) continue;
            long fill = Math.min(remaining, ask.remainingQuantity());
            reserve = Math.addExact(reserve, Math.multiplyExact(fill, ask.priceMinor()));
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
        positionRepository.upsert(new Position(
                playerId, ticker, position.quantity(), position.reservedQuantity() + quantity, position.avgPriceMinor()
        ));
    }

    private void releaseSellShares(UUID playerId, String ticker, long quantity) {
        if (quantity <= 0) return;
        Position position = positionRepository.findForUpdate(playerId, ticker)
                .orElseThrow(() -> new ApiException(HttpStatus.CONFLICT, "INSUFFICIENT_SHARES", "Position not found"));
        long newReserved = position.reservedQuantity() - quantity;
        if (newReserved < 0) {
            throw new ApiException(HttpStatus.CONFLICT, "INVALID_RESERVE_RELEASE", "Reserved shares would become negative");
        }
        positionRepository.upsert(new Position(
                playerId, ticker, position.quantity(), newReserved, position.avgPriceMinor()
        ));
    }

    private void applyTrade(String ticker, UUID buyerId, UUID sellerId, long quantity, long priceMinor,
                            long buyerReservedReleaseMinor) {
        if (buyerId.equals(sellerId)) {
            throw new ApiException(HttpStatus.CONFLICT, "SELF_TRADE", "Self-trade is not allowed");
        }
        long cost = Math.multiplyExact(quantity, priceMinor);

        Account buyer = accountRepository.findByPlayerIdForUpdate(buyerId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ACCOUNT_NOT_FOUND", "Buyer account not found"));
        Account seller = accountRepository.findByPlayerIdForUpdate(sellerId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ACCOUNT_NOT_FOUND", "Seller account not found"));

        if (buyer.reservedMinor() < buyerReservedReleaseMinor || buyer.balanceMinor() < cost) {
            throw new ApiException(HttpStatus.CONFLICT, "INSUFFICIENT_FUNDS", "Buyer has insufficient funds/reserve");
        }
        accountRepository.updateBalance(buyerId, buyer.balanceMinor() - cost, buyer.reservedMinor() - buyerReservedReleaseMinor);
        accountRepository.updateBalance(sellerId, seller.balanceMinor() + cost, seller.reservedMinor());

        Position sellerPos = positionRepository.findForUpdate(sellerId, ticker)
                .orElseThrow(() -> new ApiException(HttpStatus.CONFLICT, "INSUFFICIENT_SHARES", "Seller position not found"));
        if (sellerPos.reservedQuantity() < quantity || sellerPos.quantity() < quantity) {
            throw new ApiException(HttpStatus.CONFLICT, "INSUFFICIENT_SHARES", "Seller has insufficient reserved shares");
        }
        positionRepository.upsert(new Position(
                sellerId, ticker,
                sellerPos.quantity() - quantity,
                sellerPos.reservedQuantity() - quantity,
                sellerPos.avgPriceMinor()
        ));

        Position buyerPos = positionRepository.findForUpdate(buyerId, ticker)
                .orElse(new Position(buyerId, ticker, 0L, 0L, 0L));
        long newQty = Math.addExact(buyerPos.quantity(), quantity);
        long newAvg = newQty == 0 ? 0L
                : Math.addExact(Math.multiplyExact(buyerPos.quantity(), buyerPos.avgPriceMinor()),
                Math.multiplyExact(quantity, priceMinor)) / newQty;
        positionRepository.upsert(new Position(buyerId, ticker, newQty, buyerPos.reservedQuantity(), newAvg));

        instrumentRepository.updateLastPrice(ticker, priceMinor);
    }

    private ExchangeDtos.OrderResponse cancelOrderTx(UUID playerId, UUID orderId) {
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
                    releaseBuyFunds(playerId, Math.multiplyExact(remaining, order.priceMinor()));
                }
            } else {
                releaseSellShares(playerId, order.ticker(), remaining);
            }
        }

        Instant now = Instant.now();
        orderRepository.updateStatus(orderId, OrderStatus.CANCELLED, now);
        Order cancelled = new Order(order.id(), order.playerId(), order.ticker(), order.side(), order.type(),
                order.quantity(), order.priceMinor(), order.filledQuantity(), OrderStatus.CANCELLED,
                order.seq(), order.createdAt(), now);
        insertOrderEvent(cancelled, "OrderCancelled", "USER_CANCEL", now);
        broadcast.publishOrderBook(order.ticker(), getOrderBookInternal(order.ticker(), 10));
        broadcast.publishOrderUpdate(order.playerId(), toOrderResponse(cancelled));
        return toOrderResponse(cancelled);
    }

    private void insertIdempotency(UUID playerId, String key, String requestHash, UUID orderId, Instant now) {
        try {
            idempotencyKeyRepository.insert(new IdempotencyKey(playerId, key, requestHash, orderId, now));
        } catch (DuplicateKeyException e) {
            // Concurrent insert: re-read and validate
            IdempotencyKey existing = idempotencyKeyRepository.find(playerId, key)
                    .orElseThrow(() -> e);
            if (!existing.requestHash().equals(requestHash)) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "IDEMPOTENCY_KEY_REUSED", "Idempotency key was already used with a different request body");
            }
            // same body - ok (caller will have already executed; but we try to avoid this by checking first)
        }
    }

    private void insertOrderEvent(Order order, String eventType, String reason, Instant now) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("eventId", UUID.randomUUID().toString());
        payload.put("eventType", eventType);
        payload.put("schemaVersion", 1);
        payload.put("occurredAt", now.toString());
        payload.put("orderId", order.id().toString());
        payload.put("playerId", order.playerId().toString());
        payload.put("ticker", order.ticker());
        payload.put("side", order.side().name());
        payload.put("type", order.type().name());
        payload.put("quantity", order.quantity());
        payload.put("priceMinor", order.priceMinor());
        payload.put("filledQuantity", order.filledQuantity());
        payload.put("status", order.status().name());
        payload.put("reason", reason);
        insertOutbox(TOPIC_ORDERS, order.ticker(), eventType, payload, now);
    }

    private void insertTradeEvent(Trade trade, Instant now) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("eventId", UUID.randomUUID().toString());
        payload.put("eventType", "TradeExecuted");
        payload.put("schemaVersion", 1);
        payload.put("occurredAt", trade.executedAt().toString());
        payload.put("tradeId", trade.id().toString());
        payload.put("ticker", trade.ticker());
        payload.put("sequence", trade.sequence());
        payload.put("priceMinor", trade.priceMinor());
        payload.put("quantity", trade.quantity());
        payload.put("buyerId", trade.buyerId().toString());
        payload.put("sellerId", trade.sellerId().toString());
        payload.put("buyOrderId", trade.buyOrderId().toString());
        payload.put("sellOrderId", trade.sellOrderId().toString());
        payload.put("kind", trade.kind().name());
        insertOutbox(TOPIC_TRADES, trade.ticker(), "TradeExecuted", payload, now);
    }

    private void insertOutbox(String topic, String key, String eventType, Map<String, Object> payload, Instant now) {
        try {
            String json = objectMapper.writeValueAsString(payload);
            String traceContext = MDC.get("traceId");
            outboxRepository.insert(new OutboxMessage(UUID.randomUUID(), topic, key, eventType, json,
                    traceContext, now, null, 0, now, null, null));
        } catch (JacksonException e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "Failed to serialize outbox payload");
        }
    }

    private ExchangeDtos.OrderResponse toOrderResponse(Order order) {
        Long avgFill = null; // not tracked per order in schema; could be computed from trades, but keep null/simple for now
        return new ExchangeDtos.OrderResponse(
                order.id(), order.ticker(), order.side(), order.type(), order.quantity(),
                order.priceMinor(), order.filledQuantity(), avgFill, order.status(), order.createdAt(), order.updatedAt()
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
                instrument.lastPriceMinor(), instrument.totalShares(), instrument.listedAt()
        );
    }

    private ExchangeDtos.OrderBookResponse getOrderBookInternal(String ticker, int depth) {
        int safeDepth = Math.min(Math.max(depth, 1), 100);
        List<ExchangeDtos.LevelResponse> bids = aggregateLevels(orderRepository.findOpenByTicker(ticker, OrderSide.BUY, 500), true, safeDepth);
        List<ExchangeDtos.LevelResponse> asks = aggregateLevels(orderRepository.findOpenByTicker(ticker, OrderSide.SELL, 500), false, safeDepth);
        Instrument instrument = instrumentRepository.findByTicker(ticker)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "UNKNOWN_TICKER", "Unknown ticker: " + ticker));
        return new ExchangeDtos.OrderBookResponse(ticker, instrument.lastPriceMinor(), bids, asks, Instant.now());
    }

    private List<ExchangeDtos.LevelResponse> aggregateLevels(List<Order> orders, boolean bids, int depth) {
        Map<Long, Long> levels = new LinkedHashMap<>();
        for (Order o : orders) {
            if (o.priceMinor() == null) continue;
            levels.merge(o.priceMinor(), o.remainingQuantity(), Long::sum);
        }
        Comparator<Map.Entry<Long, Long>> cmp = Map.Entry.comparingByKey();
        if (bids) cmp = cmp.reversed();
        return levels.entrySet().stream()
                .sorted(cmp)
                .limit(depth)
                .map(e -> new ExchangeDtos.LevelResponse(e.getKey(), e.getValue()))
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

    public record PlaceOrderResult(ExchangeDtos.OrderResponse order, boolean replayed) {}

    private record MatchOutcome(Order order, long unusedBuyReserveMinor) {}
}
