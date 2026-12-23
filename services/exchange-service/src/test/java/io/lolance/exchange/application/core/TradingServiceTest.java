package io.lolance.exchange.application.core;

import io.lolance.exchange.api.dto.ExchangeDtos;
import io.lolance.exchange.api.error.ApiException;
import io.lolance.exchange.domain.enums.OrderSide;
import io.lolance.exchange.domain.enums.OrderType;
import io.lolance.exchange.domain.enums.PlayerKind;
import io.lolance.exchange.domain.enums.PlayerStatus;
import io.lolance.exchange.domain.model.Account;
import io.lolance.exchange.domain.model.Instrument;
import io.lolance.exchange.domain.model.Order;
import io.lolance.exchange.domain.model.Player;
import io.lolance.exchange.domain.model.Position;
import io.lolance.exchange.infrastructure.persistence.*;
import io.lolance.exchange.infrastructure.tracing.TraceContextPropagator;
import io.lolance.exchange.infrastructure.websocket.TradeBroadcastPublisher;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class TradingServiceTest {
    OrderRepository orderRepository = mock(OrderRepository.class);
    TradeRepository tradeRepository = mock(TradeRepository.class);
    AccountRepository accountRepository = mock(AccountRepository.class);
    PositionRepository positionRepository = mock(PositionRepository.class);
    InstrumentRepository instrumentRepository = mock(InstrumentRepository.class);
    IdempotencyKeyRepository idempotencyKeyRepository = mock(IdempotencyKeyRepository.class);
    OutboxRepository outboxRepository = mock(OutboxRepository.class);
    TransactionTemplate tx = mock(TransactionTemplate.class);
    PlayerRepository playerRepository = mock(PlayerRepository.class);
    TradeBroadcastPublisher broadcast = mock(TradeBroadcastPublisher.class);
    MemeEventService memeEventService = mock(MemeEventService.class);
    TraceContextPropagator traceContextPropagator;
    TradingService service;

    @BeforeEach
    void setUp() {
        when(tx.execute(any())).thenAnswer(inv -> ((TransactionCallback<?>) inv.getArgument(0)).doInTransaction(null));
        traceContextPropagator = new TraceContextPropagator(mock(io.micrometer.tracing.Tracer.class));
        service = new TradingService(orderRepository, tradeRepository, accountRepository, positionRepository,
                instrumentRepository, idempotencyKeyRepository, outboxRepository, tx, new ObjectMapper(),
                broadcast, playerRepository, new SimpleMeterRegistry(), traceContextPropagator,
                memeEventService, 0, 0, 1);
    }

    @Test
    void placeOrdersBatch_reportsPerItemFailuresAndContinues() {
        when(instrumentRepository.findByTicker("PEPE")).thenReturn(Optional.empty());
        UUID player = UUID.randomUUID();
        ExchangeDtos.PlaceOrderRequest req = new ExchangeDtos.PlaceOrderRequest(
                "PEPE", OrderSide.BUY, OrderType.LIMIT, 1, 100L);
        var results = service.placeOrdersBatch(player, java.util.List.of(
                new ExchangeDtos.BatchPlaceOrderItem("k1", req),
                new ExchangeDtos.BatchPlaceOrderItem("k2", req)));

        assertThat(results).hasSize(2);
        assertThat(results).allSatisfy(r -> {
            assertThat(r.success()).isFalse();
            assertThat(r.errorCode()).isEqualTo("UNKNOWN_TICKER");
        });
        assertThat(results.get(0).index()).isZero();
        assertThat(results.get(1).index()).isEqualTo(1);
    }

    @Test
    void placeOrder_requiresIdempotencyKey() {
        ExchangeDtos.PlaceOrderRequest req = new ExchangeDtos.PlaceOrderRequest("PEPE", OrderSide.BUY, OrderType.LIMIT, 1, 100L);
        assertThatThrownBy(() -> service.placeOrder(UUID.randomUUID(), " ", req))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).status().value()).isEqualTo(400));
    }

    @Test
    void placeOrder_rejectsUnknownTicker() {
        when(instrumentRepository.findByTicker("PEPE")).thenReturn(Optional.empty());
        ExchangeDtos.PlaceOrderRequest req = new ExchangeDtos.PlaceOrderRequest("PEPE", OrderSide.BUY, OrderType.LIMIT, 1, 100L);
        assertThatThrownBy(() -> service.placeOrder(UUID.randomUUID(), "k1", req))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).code()).isEqualTo("UNKNOWN_TICKER"));
    }

    @Test
    void placeOrder_validatesLimitAndMarketPriceRules() {
        UUID player = UUID.randomUUID();
        when(instrumentRepository.findByTicker("PEPE")).thenReturn(Optional.of(new io.lolance.exchange.domain.model.Instrument(
                "PEPE", UUID.randomUUID(), io.lolance.exchange.domain.enums.InstrumentStatus.TRADING, 100, 1000, java.time.Instant.now())));
        when(idempotencyKeyRepository.find(player, "k1")).thenReturn(Optional.empty());
        when(idempotencyKeyRepository.find(player, "k2")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.placeOrder(player, "k1",
                new ExchangeDtos.PlaceOrderRequest("PEPE", OrderSide.BUY, OrderType.LIMIT, 1, null)))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.placeOrder(player, "k2",
                new ExchangeDtos.PlaceOrderRequest("PEPE", OrderSide.BUY, OrderType.MARKET, 1, 100L)))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void cancelOrder_notFoundAndNotOwned() {
        UUID player = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        when(orderRepository.findById(orderId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.cancelOrder(player, orderId))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).code()).isEqualTo("ORDER_NOT_FOUND"));

        // different owner - service does not leak existence
        when(orderRepository.findById(orderId)).thenReturn(Optional.of(new io.lolance.exchange.domain.model.Order(
                orderId, UUID.randomUUID(), "PEPE", OrderSide.BUY, OrderType.LIMIT, 1, 100L, 0,
                io.lolance.exchange.domain.enums.OrderStatus.OPEN, 1L, java.time.Instant.now(), java.time.Instant.now(), null)));
        assertThatThrownBy(() -> service.cancelOrder(player, orderId))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).status().value()).isIn(403, 404));
    }

    // ---- Phase 3: broadcasts deferred until after commit ----

    @Test
    void placeOrder_matchFlushedAfterCommit_tradeThenOrderBookExactlyOnce() {
        UUID buyer = UUID.randomUUID();
        stubMatchingBuy(buyer);
        var result = service.placeOrder(buyer, "k-ok",
                new ExchangeDtos.PlaceOrderRequest("PEPE", OrderSide.BUY, OrderType.LIMIT, 4, 200L));
        assertThat(result.order().status().name()).isEqualTo("FILLED");
        // Bounded load: only the prefix covering the aggressor quantity is fetched.
        verify(orderRepository).findOppositePrefixForUpdate(eq("PEPE"), eq(OrderSide.SELL), eq(buyer), eq(4L));
        var inOrder = inOrder(broadcast);
        inOrder.verify(broadcast, times(1)).publishTrade(eq("PEPE"), any());
        inOrder.verify(broadcast, times(1)).publishOrderBook(eq("PEPE"), any());
        verifyNoMoreInteractions(broadcast);
    }

    @Test
    void placeOrder_failureAfterFillInsideTx_sendsNoBroadcast() {
        UUID buyer = UUID.randomUUID();
        stubMatchingBuy(buyer);
        // Failure after the fill has been persisted + trade broadcast collected,
        // still inside the tx callback: the tx "rolls back" (mock throws), so
        // the collector must be discarded and nothing sent.
        doThrow(new RuntimeException("boom post-fill"))
                .when(orderRepository).updateAfterFill(any(), anyLong(), any(), any());
        assertThatThrownBy(() -> service.placeOrder(buyer, "k-fail",
                new ExchangeDtos.PlaceOrderRequest("PEPE", OrderSide.BUY, OrderType.LIMIT, 4, 200L)))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("boom post-fill");
        verify(broadcast, never()).publishTrade(anyString(), any());
        verify(broadcast, never()).publishOrderBook(anyString(), any());
        verifyNoInteractions(broadcast);
    }

    @Test
    void cancelOrder_successFlushedAfterCommit_orderBookThenOrderUpdate() {
        UUID buyer = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        stubCancellableOrder(buyer, orderId);
        var cancelled = service.cancelOrder(buyer, orderId);
        assertThat(cancelled.statusReason()).isEqualTo("USER_CANCEL");
        verify(orderRepository).updateStatusAndReason(
                eq(orderId), eq(io.lolance.exchange.domain.enums.OrderStatus.CANCELLED), eq("USER_CANCEL"), any());
        var inOrder = inOrder(broadcast);
        inOrder.verify(broadcast, times(1)).publishOrderBook(eq("PEPE"), any());
        inOrder.verify(broadcast, times(1)).publishOrderUpdate(eq(buyer), any());
        verifyNoMoreInteractions(broadcast);
    }

    @Test
    void cancelOrder_failureInsideTx_sendsNoBroadcast() {
        UUID buyer = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        stubCancellableOrder(buyer, orderId);
        doThrow(new RuntimeException("boom cancel"))
                .when(orderRepository).updateStatusAndReason(eq(orderId), any(), any(), any());
        assertThatThrownBy(() -> service.cancelOrder(buyer, orderId))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("boom cancel");
        verifyNoInteractions(broadcast);
    }

    @Test
    void placeOrder_marketNoLiquidity_setsRejectionReason() {
        UUID buyer = UUID.randomUUID();
        var now = java.time.Instant.now();
        var instrument = new Instrument("PEPE", UUID.randomUUID(),
                io.lolance.exchange.domain.enums.InstrumentStatus.TRADING, 100, 1000, now);
        when(idempotencyKeyRepository.find(buyer, "k-no-liquidity")).thenReturn(Optional.empty());
        when(instrumentRepository.findByTickerForUpdate("PEPE")).thenReturn(Optional.of(instrument));
        when(orderRepository.nextSeq("PEPE")).thenReturn(1L);
        when(orderRepository.findOppositePrefixForUpdate(eq("PEPE"), any(), any(), anyLong()))
                .thenReturn(java.util.List.of());

        var result = service.placeOrder(buyer, "k-no-liquidity",
                new ExchangeDtos.PlaceOrderRequest("PEPE", OrderSide.BUY, OrderType.MARKET, 1, null));

        assertThat(result.order().status()).isEqualTo(io.lolance.exchange.domain.enums.OrderStatus.REJECTED);
        assertThat(result.order().statusReason()).isEqualTo("MARKET_NO_LIQUIDITY");
        verify(orderRepository).updateStatusAndReason(
                any(), eq(io.lolance.exchange.domain.enums.OrderStatus.REJECTED),
                eq("MARKET_NO_LIQUIDITY"), any());
    }

    @Test
    void broadcastBuffer_collectsAndFlushesInOrder_discardableOnRollback() {
        var buffer = new TradingService.BroadcastBuffer();
        var publisher = mock(TradeBroadcastPublisher.class);
        var trade = new ExchangeDtos.TradeResponse(UUID.randomUUID(), "PEPE", 1, 100L, 4,
                UUID.randomUUID(), UUID.randomUUID(), io.lolance.exchange.domain.enums.TradeKind.MATCH, java.time.Instant.now());
        var book = new ExchangeDtos.OrderBookResponse("PEPE", 100L, java.util.List.of(), java.util.List.of(), java.time.Instant.now());
        buffer.addTrade("PEPE", trade);
        buffer.addOrderBook("PEPE", book);
        assertThat(buffer.size()).isEqualTo(2);
        // Rollback path: buffer dropped without flush -> publisher sees nothing.
        verifyNoInteractions(publisher);
        buffer.flushTo(publisher);
        var inOrder = inOrder(publisher);
        inOrder.verify(publisher).publishTrade("PEPE", trade);
        inOrder.verify(publisher).publishOrderBook("PEPE", book);
    }

    // ---- Phase 5: deadlock retry classification + arithmetic mapping ----

    @Test
    void retryClassification_sqlStateInCauseChain() throws Exception {
        var deadlock = new RuntimeException("wrap",
                new java.sql.SQLException("deadlock detected", "40P01"));
        assertThat(TradingService.isRetryableDeadlock(deadlock)).isTrue();
        var serialization = new org.jooq.exception.DataAccessException("ser",
                new java.sql.SQLException("serialization", "40001"));
        assertThat(TradingService.isRetryableDeadlock(serialization)).isTrue();
        var integrity = new org.springframework.dao.DataIntegrityViolationException("dup",
                new java.sql.SQLException("unique", "23505"));
        assertThat(TradingService.isRetryableDeadlock(integrity)).isFalse();
        assertThat(TradingService.isRetryableDeadlock(new RuntimeException("boom"))).isFalse();
    }

    @Test
    void deadlockRetry_reexecutesWholeAttempt() {
        java.util.concurrent.atomic.AtomicInteger attempts = new java.util.concurrent.atomic.AtomicInteger();
        String out = TradingService.executeWithDeadlockRetry(() -> {
            if (attempts.incrementAndGet() < 3) {
                throw new RuntimeException(new java.sql.SQLException("deadlock", "40P01"));
            }
            return "ok";
        });
        assertThat(out).isEqualTo("ok");
        assertThat(attempts.get()).isEqualTo(3);
    }

    @Test
    void placeOrder_arithmeticOverflow_surfacesAs422() {
        UUID buyer = UUID.randomUUID();
        stubMatchingBuy(buyer);
        // quantity * price overflows in computeBuyReserve (LIMIT path)
        var req = new ExchangeDtos.PlaceOrderRequest("PEPE", OrderSide.BUY, OrderType.LIMIT, 10_000, Long.MAX_VALUE / 2);
        assertThatThrownBy(() -> service.placeOrder(buyer, "k-overflow", req))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).status().value()).isEqualTo(422));
    }

    // ---- Economic fixes: trading fees, dust last-price guard, delisting VWAP clamp ----

    @Test
    void computeFeeMinor_roundsUpAndHandlesZeroAndLargeValues() {
        assertThat(TradingService.computeFeeMinor(0L, 10)).isZero();
        assertThat(TradingService.computeFeeMinor(1000L, 0)).isZero();
        // Dust order cannot evade fee: ceil(1 * 10 / 10_000) == 1
        assertThat(TradingService.computeFeeMinor(1L, 10)).isEqualTo(1L);
        assertThat(TradingService.computeFeeMinor(400L, 10)).isEqualTo(1L);
        assertThat(TradingService.computeFeeMinor(10_000L, 10)).isEqualTo(10L);
        assertThat(TradingService.computeFeeMinor(10_001L, 10)).isEqualTo(11L);
        // Huge notional must not overflow intermediate long multiplication
        assertThat(TradingService.computeFeeMinor(1_000_000_000_000_000L, 10)).isEqualTo(1_000_000_000_000L);
    }

    @Test
    void placeOrder_withFees_conservesCashAndCreditsSystemFeeAccount() {
        TradingService feeService = new TradingService(orderRepository, tradeRepository, accountRepository,
                positionRepository, instrumentRepository, idempotencyKeyRepository, outboxRepository, tx,
                new ObjectMapper(), broadcast, playerRepository, new SimpleMeterRegistry(),
                traceContextPropagator, memeEventService, 10, 10, 5);

        UUID buyer = UUID.randomUUID();
        UUID seller = UUID.randomUUID();
        UUID system = UUID.randomUUID();
        var now = java.time.Instant.now();
        var instrument = new Instrument("PEPE", UUID.randomUUID(),
                io.lolance.exchange.domain.enums.InstrumentStatus.TRADING, 100, 1000, now);
        var restingSell = new Order(UUID.randomUUID(), seller, "PEPE", OrderSide.SELL, OrderType.LIMIT, 10, 100L, 0,
                io.lolance.exchange.domain.enums.OrderStatus.OPEN, 1L, now, now, null);

        when(memeEventService.ensureSystemPlayer(any())).thenReturn(system);
        when(idempotencyKeyRepository.find(buyer, "k-fee")).thenReturn(Optional.empty());
        when(instrumentRepository.findByTickerForUpdate("PEPE")).thenReturn(Optional.of(instrument));
        when(instrumentRepository.findByTicker("PEPE")).thenReturn(Optional.of(instrument));
        when(orderRepository.nextSeq("PEPE")).thenReturn(2L);
        when(orderRepository.findOppositePrefixForUpdate(eq("PEPE"), eq(OrderSide.SELL), any(), anyLong()))
                .thenReturn(java.util.List.of(restingSell));
        when(orderRepository.aggregateLevels(anyString(), any(), anyInt())).thenReturn(java.util.List.of());
        // Reserve for qty=4 @ limit=200 with 10 bps: 4*200 + 4*ceil(200*10/10000) = 800 + 4 = 804
        when(accountRepository.findByPlayerIdForUpdate(buyer))
                .thenReturn(Optional.of(new Account(buyer, 1_000_000L, 0L)),
                        Optional.of(new Account(buyer, 1_000_000L, 804L)));
        when(accountRepository.findByPlayerIdForUpdate(seller)).thenReturn(Optional.of(new Account(seller, 0L, 0L)));
        when(accountRepository.findByPlayerIdForUpdate(system)).thenReturn(Optional.of(new Account(system, 0L, 0L)));
        when(positionRepository.findForUpdate(seller, "PEPE")).thenReturn(Optional.of(new Position(seller, "PEPE", 10, 10, 1000)));
        when(positionRepository.findForUpdate(buyer, "PEPE")).thenReturn(Optional.of(new Position(buyer, "PEPE", 0, 0, 0)));
        when(tradeRepository.nextSequence("PEPE")).thenReturn(1L);

        var result = feeService.placeOrder(buyer, "k-fee",
                new ExchangeDtos.PlaceOrderRequest("PEPE", OrderSide.BUY, OrderType.LIMIT, 4, 200L));

        assertThat(result.order().status().name()).isEqualTo("FILLED");
        // Execution notional = 4 * 100 = 400; buyerFee = ceil(400*10/10000) = 1; sellerFee = 1; system += 2.
        verify(accountRepository).updateBalance(buyer, 1_000_000L - 401L, 0L);
        verify(accountRepository).updateBalance(seller, 399L, 0L);
        verify(accountRepository).updateBalance(system, 2L, 0L);
        // qty=4 < minLastPriceTradeQty=5 -> headline last price must NOT be moved by small trade.
        verify(instrumentRepository, never()).updateLastPrice(anyString(), anyLong());
    }

    @Test
    void clampSettlementPrice_boundsPumpedAndDumpedPrices() {
        assertThat(MemeEventService.clampSettlementPrice(1_000_000L, 100L, 5)).isEqualTo(500L);
        assertThat(MemeEventService.clampSettlementPrice(1L, 100L, 5)).isEqualTo(20L);
        assertThat(MemeEventService.clampSettlementPrice(250L, 100L, 5)).isEqualTo(250L);
    }

    private void stubMatchingBuy(UUID buyer) {
        UUID seller = UUID.randomUUID();
        var now = java.time.Instant.now();
        var instrument = new Instrument("PEPE", UUID.randomUUID(),
                io.lolance.exchange.domain.enums.InstrumentStatus.TRADING, 100, 1000, now);
        var restingSell = new Order(UUID.randomUUID(), seller, "PEPE", OrderSide.SELL, OrderType.LIMIT, 10, 100L, 0,
                io.lolance.exchange.domain.enums.OrderStatus.OPEN, 1L, now, now,
                null);
        when(idempotencyKeyRepository.find(buyer, "k-ok")).thenReturn(Optional.empty());
        when(idempotencyKeyRepository.find(buyer, "k-fail")).thenReturn(Optional.empty());
        when(instrumentRepository.findByTickerForUpdate("PEPE")).thenReturn(Optional.of(instrument));
        when(instrumentRepository.findByTicker("PEPE")).thenReturn(Optional.of(instrument));
        when(orderRepository.nextSeq("PEPE")).thenReturn(2L);
        when(orderRepository.findOppositePrefixForUpdate(eq("PEPE"), eq(OrderSide.SELL), any(), anyLong()))
                .thenReturn(java.util.List.of(restingSell));
        when(orderRepository.aggregateLevels(anyString(), any(), anyInt())).thenReturn(java.util.List.of());
        // 1st call: reserve check (no reserve yet); later calls (applyTrade / release): 4*200 reserved.
        when(accountRepository.findByPlayerIdForUpdate(buyer))
                .thenReturn(Optional.of(new Account(buyer, 1_000_000L, 0L)),
                        Optional.of(new Account(buyer, 1_000_200L, 800L)),
                        Optional.of(new Account(buyer, 1_000_200L, 800L)));
        when(accountRepository.findByPlayerIdForUpdate(seller)).thenReturn(Optional.of(new Account(seller, 0L, 0L)));
        when(positionRepository.findForUpdate(seller, "PEPE")).thenReturn(Optional.of(new Position(seller, "PEPE", 10, 10, 1000)));
        when(positionRepository.findForUpdate(buyer, "PEPE")).thenReturn(Optional.of(new Position(buyer, "PEPE", 0, 0, 0)));
        when(tradeRepository.nextSequence("PEPE")).thenReturn(1L);
        when(playerRepository.findById(any())).thenReturn(Optional.of(
                new Player(buyer, "B", PlayerKind.HUMAN, PlayerStatus.ACTIVE, null, null, now, now)));
    }

    private void stubCancellableOrder(UUID buyer, UUID orderId) {
        var now = java.time.Instant.now();
        var instrument = new Instrument("PEPE", UUID.randomUUID(),
                io.lolance.exchange.domain.enums.InstrumentStatus.TRADING, 100, 1000, now);
        var order = new Order(orderId, buyer, "PEPE", OrderSide.BUY, OrderType.LIMIT, 4, 200L, 0,
                io.lolance.exchange.domain.enums.OrderStatus.OPEN, 1L, now, now,
                null);
        when(orderRepository.findById(orderId)).thenReturn(Optional.of(order));
        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(order));
        when(accountRepository.findByPlayerIdForUpdate(buyer)).thenReturn(Optional.of(new Account(buyer, 1_000_000L, 800L)));
        when(instrumentRepository.findByTicker("PEPE")).thenReturn(Optional.of(instrument));
    }
}
