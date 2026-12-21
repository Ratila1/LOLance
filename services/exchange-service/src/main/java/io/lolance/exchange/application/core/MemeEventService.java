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
import io.lolance.exchange.domain.model.ApiKey;
import io.lolance.exchange.domain.model.Instrument;
import io.lolance.exchange.domain.model.Order;
import io.lolance.exchange.domain.model.OutboxMessage;
import io.lolance.exchange.domain.model.Player;
import io.lolance.exchange.domain.model.Position;
import io.lolance.exchange.domain.model.Trade;
import io.lolance.exchange.infrastructure.messaging.MemeDelistedEvent;
import io.lolance.exchange.infrastructure.messaging.MemeListedEvent;
import io.lolance.exchange.infrastructure.security.ApiKeyAuthenticationFilter;
import io.lolance.exchange.infrastructure.persistence.AccountRepository;
import io.lolance.exchange.infrastructure.persistence.ApiKeyRepository;
import io.lolance.exchange.infrastructure.persistence.InstrumentRepository;
import io.lolance.exchange.infrastructure.persistence.OrderRepository;
import io.lolance.exchange.infrastructure.persistence.OutboxRepository;
import io.lolance.exchange.infrastructure.persistence.PlayerRepository;
import io.lolance.exchange.infrastructure.persistence.PositionRepository;
import io.lolance.exchange.infrastructure.persistence.TradeRepository;
import io.lolance.exchange.infrastructure.tracing.TraceContextPropagator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.security.SecureRandom;

@Service
public class MemeEventService {
    private static final Logger log = LoggerFactory.getLogger(MemeEventService.class);
    private static final String TOPIC_TRADES = "trades";
    private static final String TOPIC_ORDERS = "orders";
    private static final String TOPIC_PLAYERS = "players";
    private static final long DEFAULT_TOTAL_SHARES = 10_000L;
    private static final long INITIAL_BALANCE_MINOR = 100_000_000L;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final InstrumentRepository instrumentRepository;
    private final PlayerRepository playerRepository;
    private final AccountRepository accountRepository;
    private final ApiKeyRepository apiKeyRepository;
    private final PositionRepository positionRepository;
    private final OrderRepository orderRepository;
    private final TradeRepository tradeRepository;
    private final OutboxRepository outboxRepository;
    private final ExchangeCoreService exchangeCoreService;
    private final ObjectMapper objectMapper;
    private final DSLContext dsl;
    private final String bootstrapApiKey;
    private final TraceContextPropagator traceContextPropagator;

    private final int delistMaxPriceMultiplier;
    private final long delistMinVwapVolume;
    private final int delistVwapLookbackHours;
    private final int maxTradingFeeBps;

    public MemeEventService(InstrumentRepository instrumentRepository,
                            PlayerRepository playerRepository,
                            AccountRepository accountRepository,
                            ApiKeyRepository apiKeyRepository,
                            PositionRepository positionRepository,
                            OrderRepository orderRepository,
                            TradeRepository tradeRepository,
                            OutboxRepository outboxRepository,
                            ExchangeCoreService exchangeCoreService,
                            ObjectMapper objectMapper,
                            DSLContext dsl,
                            TraceContextPropagator traceContextPropagator,
                            @Value("${exchange.bootstrap.market-maker-api-key:}") String bootstrapApiKey,
                            @Value("${exchange.delisting.max-price-multiplier:5}") int delistMaxPriceMultiplier,
                            @Value("${exchange.delisting.min-vwap-volume:10}") long delistMinVwapVolume,
                            @Value("${exchange.delisting.vwap-lookback-hours:24}") int delistVwapLookbackHours,
                            @Value("${exchange.fees.maker-bps:10}") int makerFeeBps,
                            @Value("${exchange.fees.taker-bps:10}") int takerFeeBps) {
        if (delistMaxPriceMultiplier < 1) {
            throw new IllegalArgumentException("exchange.delisting.max-price-multiplier must be >= 1");
        }
        if (delistMinVwapVolume < 1) {
            throw new IllegalArgumentException("exchange.delisting.min-vwap-volume must be >= 1");
        }
        if (delistVwapLookbackHours < 1) {
            throw new IllegalArgumentException("exchange.delisting.vwap-lookback-hours must be >= 1");
        }
        this.instrumentRepository = instrumentRepository;
        this.playerRepository = playerRepository;
        this.accountRepository = accountRepository;
        this.apiKeyRepository = apiKeyRepository;
        this.positionRepository = positionRepository;
        this.orderRepository = orderRepository;
        this.tradeRepository = tradeRepository;
        this.outboxRepository = outboxRepository;
        this.exchangeCoreService = exchangeCoreService;
        this.objectMapper = objectMapper;
        this.dsl = dsl;
        this.bootstrapApiKey = bootstrapApiKey;
        this.traceContextPropagator = traceContextPropagator;
        this.delistMaxPriceMultiplier = delistMaxPriceMultiplier;
        this.delistMinVwapVolume = delistMinVwapVolume;
        this.delistVwapLookbackHours = delistVwapLookbackHours;
        this.maxTradingFeeBps = Math.max(makerFeeBps, takerFeeBps);
    }

    @Transactional
    public void handleMemeListed(MemeListedEvent event) {
        validateListed(event);
        String ticker = event.ticker().trim().toUpperCase(java.util.Locale.ROOT);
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
        Instrument instrument = new Instrument(
                ticker,
                event.memeId(),
                InstrumentStatus.TRADING,
                event.initialPriceMinor(),
                totalShares,
                now,
                event.initialPriceMinor());
        // Race-safe second line of defence after the pre-checks above (Phase 6):
        // ON CONFLICT (ticker) DO NOTHING instead of a unique violation aborting the tx.
        if (!instrumentRepository.insertIfAbsent(instrument)) {
            Instrument raced = instrumentRepository.findByTicker(ticker)
                    .orElseThrow(() -> new ApiException(HttpStatus.CONFLICT, "TICKER_ALREADY_EXISTS",
                            "Ticker already exists for another meme: " + ticker));
            if (raced.memeId().equals(event.memeId())) {
                log.info("MemeListed ignored (idempotent ticker+meme, concurrent insert): ticker={}", ticker);
                return;
            }
            throw new ApiException(HttpStatus.CONFLICT, "TICKER_ALREADY_EXISTS", "Ticker already exists for another meme: " + ticker);
        }

        UUID mmPlayerId = ensureMarketMakerPlayer();
        // Give MM the full float for this instrument at initial price (bootstrap inventory).
        Position mmPos = positionRepository.findForUpdate(mmPlayerId, ticker)
                .orElse(new Position(mmPlayerId, ticker, 0L, 0L, 0L));
        positionRepository.upsert(mmPos.acquired(totalShares, event.initialPriceMinor()));

        log.info("Instrument listed from MemeListed: ticker={} memeId={} totalShares={} mmPlayerId={}", ticker, event.memeId(), totalShares, mmPlayerId);
    }

    @Transactional
    public void handleMemeDelisted(MemeDelistedEvent event) {
        validateDelisted(event);
        String ticker = event.ticker().trim().toUpperCase(java.util.Locale.ROOT);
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

        // Settlement: sell all positions to SYSTEM treasury at VWAP/clamped price (not raw lastPriceMinor)
        // to prevent sybil wash-trade pumps from printing arbitrary HYP on delisting.
        UUID systemPlayerId = ensureSystemPlayer(now);
        long price = resolveDelistSettlementPrice(instrument, now);
        List<Position> positions = positionRepository.findByTickerForUpdate(ticker);
        for (Position pos : positions) {
            long qty = pos.availableQuantity(); // only free qty; reserved should be 0 after cancel
            if (pos.playerId().equals(systemPlayerId)) continue;
            if (qty <= 0) {
                // Nothing to settle, unless reserved qty remains (shouldn't after cancel) —
                // delegate so settlePosition's reserved check fails the transaction loudly.
                if (pos.reservedQuantity() > 0) {
                    settlePosition(ticker, pos.playerId(), systemPlayerId, qty, price, now);
                }
                continue;
            }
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
                long notional = Math.multiplyExact(remaining, order.priceMinor());
                long feeReserve = Math.multiplyExact(remaining, TradingService.computeFeeMinor(order.priceMinor(), maxTradingFeeBps));
                long release = Math.addExact(notional, feeReserve);
                long newReserved = account.reservedMinor() - release;
                if (newReserved < 0) {
                    throw new ApiException(HttpStatus.CONFLICT, "INVALID_RESERVE_RELEASE",
                            "Delist cancel would drive reserved balance negative for order " + order.id());
                }
                accountRepository.updateBalance(order.playerId(), account.balanceMinor(), newReserved);
            } else if (order.side() == OrderSide.SELL) {
                Position pos = positionRepository.findForUpdate(order.playerId(), order.ticker())
                        .orElse(new Position(order.playerId(), order.ticker(), 0L, 0L, 0L));
                long newReserved = pos.reservedQuantity() - remaining;
                if (newReserved < 0) {
                    throw new ApiException(HttpStatus.CONFLICT, "INVALID_RESERVE_RELEASE",
                            "Delist cancel would drive reserved shares negative for order " + order.id());
                }
                positionRepository.upsert(pos.withReservedQuantity(newReserved));
            }
        }
        orderRepository.updateStatusAndReason(order.id(), OrderStatus.CANCELLED, "DELISTED", now);
        Order cancelled = new Order(order.id(), order.playerId(), order.ticker(), order.side(), order.type(),
                order.quantity(), order.priceMinor(), order.filledQuantity(), OrderStatus.CANCELLED,
                order.seq(), order.createdAt(), now, "DELISTED");
        insertOrderEvent(cancelled, "OrderCancelled", "DELISTED", now);
    }

    private void settlePosition(String ticker, UUID sellerId, UUID systemBuyerId, long quantity, long priceMinor, Instant now) {
        Position sellerPos = positionRepository.findForUpdate(sellerId, ticker)
                .orElse(null);
        if (sellerPos == null) {
            throw new ApiException(HttpStatus.CONFLICT, "DELIST_SETTLEMENT_FAILED",
                    "Seller position not found for delist settlement: " + sellerId + " " + ticker);
        }
        if (sellerPos.reservedQuantity() != 0) {
            throw new ApiException(HttpStatus.CONFLICT, "DELIST_SETTLEMENT_FAILED",
                    "Seller position still has reserved quantity at delist settlement: " + sellerId + " " + ticker);
        }
        if (sellerPos.availableQuantity() < quantity) {
            throw new ApiException(HttpStatus.CONFLICT, "DELIST_SETTLEMENT_FAILED",
                    "Seller available quantity is below settlement quantity: " + sellerId + " " + ticker);
        }
        Account seller = accountRepository.findByPlayerIdForUpdate(sellerId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ACCOUNT_NOT_FOUND", "Seller account not found"));

        long cost = Math.multiplyExact(quantity, priceMinor);
        // Treasury issuance/redemption is off-ledger: do NOT debit the SYSTEM account.
        // accounts has CHECK(balance_minor >= 0) and CHECK(reserved <= balance) for ALL
        // accounts including SYSTEM (V1), and SYSTEM starts at 0, so a money leg through
        // it would always violate the CHECK and roll back the whole delist. Settlement
        // burns the seller position, credits the SYSTEM position, and credits the seller
        // balance; the treasury money leg is issuance outside this ledger.
        accountRepository.updateBalance(sellerId, Math.addExact(seller.balanceMinor(), cost), seller.reservedMinor());

        positionRepository.upsert(new Position(sellerId, ticker, sellerPos.quantity() - quantity,
                sellerPos.reservedQuantity(), sellerPos.costAfterSelling(quantity)));
        Position systemPos = positionRepository.findForUpdate(systemBuyerId, ticker)
                .orElse(new Position(systemBuyerId, ticker, 0L, 0L, 0L));
        positionRepository.upsert(systemPos.acquired(quantity, priceMinor));

        long seq = tradeRepository.nextSequence(ticker);
        Trade trade = new Trade(UUID.randomUUID(), ticker, seq, priceMinor, quantity,
                systemBuyerId, sellerId, null, null, TradeKind.DELISTING_SETTLEMENT, now);
        tradeRepository.insert(trade);
        insertTradeEvent(trade, now);
        instrumentRepository.updateLastPrice(ticker, priceMinor);
    }

    public UUID ensureMarketMakerPlayer() {
        return playerRepository.findFirstByKind(PlayerKind.MARKET_MAKER)
                .map(Player::id)
                .orElseGet(() -> createMarketMakerPlayer());
    }

    public UUID ensureSystemPlayer(Instant now) {
        return ensureSingletonPlayer(PlayerKind.SYSTEM, "System Treasury", now);
    }

    long resolveDelistSettlementPrice(Instrument instrument, Instant now) {
        Instant since = now.minus(Duration.ofHours(delistVwapLookbackHours));
        TradeRepository.VwapResult vwap = tradeRepository.computeMatchVwap(instrument.ticker(), since);
        long anchor = instrument.initialPriceMinor() > 0 ? instrument.initialPriceMinor() : Math.max(1L, instrument.lastPriceMinor());
        long candidate = (vwap.totalVolume() >= delistMinVwapVolume && vwap.vwapPriceMinor() > 0)
                ? vwap.vwapPriceMinor()
                : anchor;
        long clamped = clampSettlementPrice(candidate, anchor, delistMaxPriceMultiplier);
        if (clamped != instrument.lastPriceMinor()) {
            log.warn("Delist settlement price adjusted: ticker={} lastPriceMinor={} vwap={} volume={} initial={} settlement={}",
                    instrument.ticker(), instrument.lastPriceMinor(), vwap.vwapPriceMinor(), vwap.totalVolume(),
                    instrument.initialPriceMinor(), clamped);
        }
        return clamped;
    }

    static long clampSettlementPrice(long candidateMinor, long initialPriceMinor, int maxPriceMultiplier) {
        if (initialPriceMinor <= 0) {
            return Math.max(1L, candidateMinor);
        }
        long minAllowed = Math.max(1L, initialPriceMinor / maxPriceMultiplier);
        long maxAllowed;
        try {
            maxAllowed = Math.multiplyExact(initialPriceMinor, maxPriceMultiplier);
        } catch (ArithmeticException e) {
            maxAllowed = Long.MAX_VALUE;
        }
        return Math.clamp(Math.max(1L, candidateMinor), minAllowed, maxAllowed);
    }

    private UUID createMarketMakerPlayer() {
        Instant now = Instant.now();
        UUID playerId = UUID.randomUUID();
        playerRepository.insert(new Player(playerId, "Market Maker", PlayerKind.MARKET_MAKER, PlayerStatus.ACTIVE, null, null, now, now));
        exchangeCoreService.createAccount(playerId, INITIAL_BALANCE_MINOR);
        registerBootstrapApiKey(playerId);
        insertPlayerRegisteredEvent(playerId, "Market Maker", PlayerKind.MARKET_MAKER, INITIAL_BALANCE_MINOR, now);
        return playerId;
    }

    private void registerBootstrapApiKey(UUID playerId) {
        String configured = bootstrapApiKey;
        if (configured != null && !configured.isBlank()) {
            String keyHash = ApiKeyAuthenticationFilter.sha256Hex(configured);
            String keyPrefix = configured.substring(0, Math.min(12, configured.length()));
            Instant now = Instant.now();
            apiKeyRepository.insert(new ApiKey(keyHash, keyPrefix, playerId, "market-maker-bootstrap",
                    now, null, now.plus(Duration.ofDays(90)), false));
            return;
        }
        log.warn("BOOTSTRAP_MM_API_KEY is empty; generated a random market-maker api key (raw key not logged)");
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String rawKey = "lol_" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        String keyHash = ApiKeyAuthenticationFilter.sha256Hex(rawKey);
        String keyPrefix = rawKey.substring(0, Math.min(12, rawKey.length()));
        Instant now = Instant.now();
        apiKeyRepository.insert(new ApiKey(keyHash, keyPrefix, playerId, "market-maker-bootstrap",
                now, null, now.plus(Duration.ofDays(90)), false));
    }

    /**
     * Race-proof singleton bootstrap (Phase 6): exactly one MARKET_MAKER and one SYSTEM
     * player ever. The partial unique index {@code idx_players_singleton_kind} (V6) makes
     * {@code INSERT ... ON CONFLICT (kind) WHERE kind IN ('MARKET_MAKER','SYSTEM') DO NOTHING}
     * atomic — concurrent first-listings block on the in-flight insert, then get no row back
     * and read the winner, instead of both inserting (or one dying on a unique violation
     * that would abort the whole transaction). No exception-based control flow.
     */
    private UUID ensureSingletonPlayer(PlayerKind kind, String displayName, Instant now) {
        UUID candidateId = UUID.randomUUID();
        OffsetDateTime odt = now.atOffset(ZoneOffset.UTC);
        Record inserted = dsl.fetchOne(
                "insert into players (id, display_name, kind, status, avatar_url, bio, created_at, updated_at) "
                        + "values (?::uuid, ?, ?, ?, null, null, ?::timestamptz, ?::timestamptz) "
                        + "on conflict (kind) where kind in ('MARKET_MAKER', 'SYSTEM') do nothing returning id",
                candidateId, displayName, kind.name(), PlayerStatus.ACTIVE.name(), odt, odt);
        if (inserted != null) {
            // We won the race and inserted the singleton: account + outbox event, exactly as before.
            exchangeCoreService.createAccount(candidateId, 0L);
            insertPlayerRegisteredEvent(candidateId, displayName, kind, 0L, now);
            return candidateId;
        }
        return playerRepository.findFirstByKind(kind)
                .map(Player::id)
                .orElseThrow(() -> new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "SINGLETON_PLAYER_MISSING",
                        "Singleton player of kind " + kind + " missing after ON CONFLICT DO NOTHING"));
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
            // One UUID: outbox id == payload eventId == Kafka event-id header.
            UUID eventId = UUID.randomUUID();
            payload.put("eventId", eventId.toString());
            String json = objectMapper.writeValueAsString(payload);
            String traceContext = traceContextPropagator.currentTraceparent();
            outboxRepository.insert(OutboxMessage.pending(eventId, topic, key, eventType, json, traceContext, now));
        } catch (JacksonException e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "Failed to serialize outbox payload");
        }
    }

    private void validateListed(MemeListedEvent event) {
        if (event == null || event.memeId() == null || (isBlank(event.ticker()) || !event.ticker().trim().toUpperCase(java.util.Locale.ROOT)
                        .matches("[A-Z0-9][A-Z0-9-]{1,15}"))
                || event.initialPriceMinor() == null
                || event.initialPriceMinor() < 1 || event.initialPriceMinor() > 1_000_000_000_000L
                || (event.totalShares() != null && (event.totalShares() < 1 || event.totalShares() > 1_000_000_000L))) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_EVENT", "MemeListed event is missing required fields or out of range");
        }
    }

    private void validateDelisted(MemeDelistedEvent event) {
        if (event == null || isBlank(event.ticker())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_EVENT", "MemeDelisted event is missing required fields");
        }
    }

    private static boolean isBlank(String s) { return s == null || s.isBlank(); }
}
