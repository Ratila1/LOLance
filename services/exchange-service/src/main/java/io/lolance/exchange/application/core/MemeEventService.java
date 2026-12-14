package io.lolance.exchange.application.core;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import io.lolance.exchange.api.error.ApiException;
import io.lolance.exchange.domain.enums.InstrumentStatus;
import io.lolance.exchange.domain.enums.OrderSide;
import io.lolance.exchange.domain.enums.OrderStatus;
import io.lolance.exchange.domain.enums.PlayerKind;
import io.lolance.exchange.domain.enums.PlayerStatus;
import io.lolance.exchange.domain.enums.TradeKind;
import io.lolance.exchange.domain.model.Account;
import io.lolance.exchange.domain.model.Instrument;
import io.lolance.exchange.domain.model.Order;
import io.lolance.exchange.domain.model.OutboxMessage;
import io.lolance.exchange.domain.model.Player;
import io.lolance.exchange.domain.model.Position;
import io.lolance.exchange.domain.model.Trade;
import io.lolance.exchange.infrastructure.messaging.MemeDelistedEvent;
import io.lolance.exchange.infrastructure.messaging.MemeListedEvent;
import io.lolance.exchange.infrastructure.persistence.AccountRepository;
import io.lolance.exchange.infrastructure.persistence.InstrumentRepository;
import io.lolance.exchange.infrastructure.persistence.OrderRepository;
import io.lolance.exchange.infrastructure.persistence.OutboxRepository;
import io.lolance.exchange.infrastructure.persistence.PlayerRepository;
import io.lolance.exchange.infrastructure.persistence.PositionRepository;
import io.lolance.exchange.infrastructure.persistence.TradeRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class MemeEventService {
    private static final Logger log = LoggerFactory.getLogger(MemeEventService.class);
    private static final String TOPIC_TRADES = "trades";
    private static final String TOPIC_ORDERS = "orders";
    private static final String TOPIC_PLAYERS = "players";
    private static final long DEFAULT_TOTAL_SHARES = 10_000L;

    private final InstrumentRepository instrumentRepository;
    private final PlayerRepository playerRepository;
    private final AccountRepository accountRepository;
    private final PositionRepository positionRepository;
    private final OrderRepository orderRepository;
    private final TradeRepository tradeRepository;
    private final OutboxRepository outboxRepository;
    private final ExchangeCoreService exchangeCoreService;
    private final ObjectMapper objectMapper;

    public MemeEventService(InstrumentRepository instrumentRepository,
                            PlayerRepository playerRepository,
                            AccountRepository accountRepository,
                            PositionRepository positionRepository,
                            OrderRepository orderRepository,
                            TradeRepository tradeRepository,
                            OutboxRepository outboxRepository,
                            ExchangeCoreService exchangeCoreService,
                            ObjectMapper objectMapper) {
        this.instrumentRepository = instrumentRepository;
        this.playerRepository = playerRepository;
        this.accountRepository = accountRepository;
        this.positionRepository = positionRepository;
        this.orderRepository = orderRepository;
        this.tradeRepository = tradeRepository;
        this.outboxRepository = outboxRepository;
        this.exchangeCoreService = exchangeCoreService;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public void handleMemeListed(MemeListedEvent event) {
        validateListed(event);
        String ticker = event.ticker().trim().toUpperCase();
        var existingByMeme = instrumentRepository.findByMemeId(event.memeId());
        if (existingByMeme.isPresent()) {
            log.info("MemeListed ignored (meme already has instrument): memeId={} ticker={}", event.memeId(), existingByMeme.get().ticker());
            return;
        }
        var existingByTicker = instrumentRepository.findByTickerForUpdate(ticker);
        if (existingByTicker.isPresent()) {
            Instrument existing = existingByTicker.get();
            if (existing.memeId().equals(event.memeId())) {
                log.info("MemeListed ignored (idempotent ticker+meme): ticker={}", ticker);
                return;
            }
            throw new ApiException(HttpStatus.CONFLICT, "TICKER_ALREADY_EXISTS", "Ticker already exists for another meme: " + ticker);
        }

        Instant now = Instant.now();
        long totalShares = event.totalShares() == null ? DEFAULT_TOTAL_SHARES : event.totalShares();
        if (totalShares <= 0) totalShares = DEFAULT_TOTAL_SHARES;
        Instrument instrument = new Instrument(ticker, event.memeId(), InstrumentStatus.TRADING, event.initialPriceMinor(), totalShares, now);
        instrumentRepository.insert(instrument);

        UUID mmPlayerId = ensureMarketMakerPlayer(now);
        // Give MM the full float for this instrument at initial price (bootstrap inventory).
        Position mmPos = positionRepository.findForUpdate(mmPlayerId, ticker)
                .orElse(new Position(mmPlayerId, ticker, 0L, 0L, 0L));
        long newQty = Math.addExact(mmPos.quantity(), totalShares);
        long avg = newQty == 0 ? 0L : ((Math.multiplyExact(mmPos.quantity(), mmPos.avgPriceMinor())
                + Math.multiplyExact(totalShares, event.initialPriceMinor())) / newQty);
        positionRepository.upsert(new Position(mmPlayerId, ticker, newQty, mmPos.reservedQuantity(), avg));

        log.info("Instrument listed from MemeListed: ticker={} memeId={} totalShares={} mmPlayerId={}", ticker, event.memeId(), totalShares, mmPlayerId);
    }

    @Transactional
    public void handleMemeDelisted(MemeDelistedEvent event) {
        validateDelisted(event);
        String ticker = event.ticker().trim().toUpperCase();
        Instrument instrument = instrumentRepository.findByTickerForUpdate(ticker).orElse(null);
        if (instrument == null) {
            log.info("MemeDelisted ignored (unknown ticker): ticker={}", ticker);
            return;
        }
        if (event.memeId() != null && !instrument.memeId().equals(event.memeId())) {
            throw new ApiException(HttpStatus.CONFLICT, "MEME_TICKER_MISMATCH", "Meme id does not match instrument ticker");
        }
        if (instrument.status() == InstrumentStatus.DELISTED) {
            log.info("MemeDelisted ignored (already delisted): ticker={}", ticker);
            return;
        }

        Instant now = Instant.now();
        instrumentRepository.updateStatus(ticker, InstrumentStatus.DELISTED);

        // Cancel all open orders and release reserves.
        List<Order> openOrders = orderRepository.findOpenByTickerForUpdate(ticker);
        for (Order order : openOrders) {
            cancelOrderForDelist(order, now);
        }

        // Settlement: sell all positions to SYSTEM treasury at last price.
        UUID systemPlayerId = ensureSystemPlayer(now);
        long price = instrument.lastPriceMinor();
        List<Position> positions = positionRepository.findByTickerForUpdate(ticker);
        for (Position pos : positions) {
            long qty = pos.availableQuantity(); // only free qty; reserved should be 0 after cancel
            if (qty <= 0) continue;
            if (pos.playerId().equals(systemPlayerId)) continue;
            settlePosition(ticker, pos.playerId(), systemPlayerId, qty, price, now);
        }

        log.info("Instrument delisted: ticker={} reason={} cancelledOrders={} ", ticker, event.reason(), openOrders.size());
    }

    private void cancelOrderForDelist(Order order, Instant now) {
        if (order.status() != OrderStatus.OPEN && order.status() != OrderStatus.PARTIALLY_FILLED) return;
        long remaining = order.remainingQuantity();
        if (remaining > 0) {
            if (order.side() == OrderSide.BUY && order.type() != io.lolance.exchange.domain.enums.OrderType.MARKET && order.priceMinor() != null) {
                Account account = accountRepository.findByPlayerIdForUpdate(order.playerId())
                        .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ACCOUNT_NOT_FOUND", "Account not found"));
                long release = Math.multiplyExact(remaining, order.priceMinor());
                long newReserved = account.reservedMinor() - release;
                if (newReserved < 0) newReserved = 0; // defensive; should not happen
                accountRepository.updateBalance(order.playerId(), account.balanceMinor(), newReserved);
            } else if (order.side() == OrderSide.SELL) {
                Position pos = positionRepository.findForUpdate(order.playerId(), order.ticker())
                        .orElse(new Position(order.playerId(), order.ticker(), 0L, 0L, 0L));
                long newReserved = pos.reservedQuantity() - remaining;
                if (newReserved < 0) newReserved = 0;
                positionRepository.upsert(new Position(order.playerId(), order.ticker(), pos.quantity(), newReserved, pos.avgPriceMinor()));
            }
        }
        orderRepository.updateStatus(order.id(), OrderStatus.CANCELLED, now);
        Order cancelled = new Order(order.id(), order.playerId(), order.ticker(), order.side(), order.type(),
                order.quantity(), order.priceMinor(), order.filledQuantity(), OrderStatus.CANCELLED,
                order.seq(), order.createdAt(), now);
        insertOrderEvent(cancelled, "OrderCancelled", "DELISTED", now);
    }

    private void settlePosition(String ticker, UUID sellerId, UUID systemBuyerId, long quantity, long priceMinor, Instant now) {
        Position sellerPos = positionRepository.findForUpdate(sellerId, ticker)
                .orElse(null);
        if (sellerPos == null || sellerPos.availableQuantity() < quantity) return;
        Account seller = accountRepository.findByPlayerIdForUpdate(sellerId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ACCOUNT_NOT_FOUND", "Seller account not found"));
        Account system = accountRepository.findByPlayerIdForUpdate(systemBuyerId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ACCOUNT_NOT_FOUND", "System account not found"));

        long cost = Math.multiplyExact(quantity, priceMinor);
        // System can go negative in this simplified model (treasury). If not desired, clamp.
        accountRepository.updateBalance(sellerId, seller.balanceMinor() + cost, seller.reservedMinor());
        accountRepository.updateBalance(systemBuyerId, system.balanceMinor() - cost, system.reservedMinor());

        positionRepository.upsert(new Position(sellerId, ticker, sellerPos.quantity() - quantity, sellerPos.reservedQuantity(), sellerPos.avgPriceMinor()));
        Position systemPos = positionRepository.findForUpdate(systemBuyerId, ticker)
                .orElse(new Position(systemBuyerId, ticker, 0L, 0L, 0L));
        long newQty = Math.addExact(systemPos.quantity(), quantity);
        long newAvg = newQty == 0 ? 0L : ((Math.multiplyExact(systemPos.quantity(), systemPos.avgPriceMinor())
                + Math.multiplyExact(quantity, priceMinor)) / newQty);
        positionRepository.upsert(new Position(systemBuyerId, ticker, newQty, systemPos.reservedQuantity(), newAvg));

        long seq = tradeRepository.nextSequence(ticker);
        Trade trade = new Trade(UUID.randomUUID(), ticker, seq, priceMinor, quantity,
                systemBuyerId, sellerId, null, null, TradeKind.DELISTING_SETTLEMENT, now);
        tradeRepository.insert(trade);
        insertTradeEvent(trade, now);
        instrumentRepository.updateLastPrice(ticker, priceMinor);
    }

    private UUID ensureMarketMakerPlayer(Instant now) {
        return playerRepository.findFirstByKind(PlayerKind.MARKET_MAKER)
                .map(Player::id)
                .orElseGet(() -> {
                    UUID id = UUID.randomUUID();
                    playerRepository.insert(new Player(id, "Market Maker", PlayerKind.MARKET_MAKER, PlayerStatus.ACTIVE, null, null, now, now));
                    exchangeCoreService.createAccount(id, 0L);
                    insertPlayerRegisteredEvent(id, "Market Maker", PlayerKind.MARKET_MAKER, 0L, now);
                    return id;
                });
    }

    private UUID ensureSystemPlayer(Instant now) {
        return playerRepository.findFirstByKind(PlayerKind.SYSTEM)
                .map(Player::id)
                .orElseGet(() -> {
                    UUID id = UUID.randomUUID();
                    playerRepository.insert(new Player(id, "System Treasury", PlayerKind.SYSTEM, PlayerStatus.ACTIVE, null, null, now, now));
                    exchangeCoreService.createAccount(id, 0L);
                    insertPlayerRegisteredEvent(id, "System Treasury", PlayerKind.SYSTEM, 0L, now);
                    return id;
                });
    }

    private void insertPlayerRegisteredEvent(UUID playerId, String displayName, PlayerKind kind, long initialBalanceMinor, Instant now) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("eventId", UUID.randomUUID().toString());
        payload.put("occurredAt", now.toString());
        payload.put("schemaVersion", 1);
        payload.put("playerId", playerId.toString());
        payload.put("displayName", displayName);
        payload.put("kind", kind.name());
        payload.put("initialBalanceMinor", initialBalanceMinor);
        insertOutbox(TOPIC_PLAYERS, playerId.toString(), "PlayerRegistered", payload, now);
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
        payload.put("buyerId", trade.buyerId() == null ? null : trade.buyerId().toString());
        payload.put("sellerId", trade.sellerId() == null ? null : trade.sellerId().toString());
        payload.put("buyOrderId", trade.buyOrderId() == null ? null : trade.buyOrderId().toString());
        payload.put("sellOrderId", trade.sellOrderId() == null ? null : trade.sellOrderId().toString());
        payload.put("kind", trade.kind().name());
        insertOutbox(TOPIC_TRADES, trade.ticker(), "TradeExecuted", payload, now);
    }

    private void insertOutbox(String topic, String key, String eventType, Map<String, Object> payload, Instant now) {
        try {
            String json = objectMapper.writeValueAsString(payload);
            String traceContext = MDC.get("traceId");
            outboxRepository.insert(OutboxMessage.pending(UUID.randomUUID(), topic, key, eventType, json, traceContext, now));
        } catch (JacksonException e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "Failed to serialize outbox payload");
        }
    }

    private void validateListed(MemeListedEvent event) {
        if (event == null || event.memeId() == null || isBlank(event.ticker()) || event.initialPriceMinor() == null || event.initialPriceMinor() <= 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_EVENT", "MemeListed event is missing required fields");
        }
    }

    private void validateDelisted(MemeDelistedEvent event) {
        if (event == null || isBlank(event.ticker())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_EVENT", "MemeDelisted event is missing required fields");
        }
    }

    private static boolean isBlank(String s) { return s == null || s.isBlank(); }
}
