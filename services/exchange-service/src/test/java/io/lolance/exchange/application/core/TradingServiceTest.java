package io.lolance.exchange.application.core;

import io.lolance.exchange.api.dto.ExchangeDtos;
import io.lolance.exchange.api.error.ApiException;
import io.lolance.exchange.domain.enums.OrderSide;
import io.lolance.exchange.domain.enums.OrderType;
import io.lolance.exchange.infrastructure.persistence.*;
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
    TradingService service;

    @BeforeEach
    void setUp() {
        when(tx.execute(any())).thenAnswer(inv -> ((TransactionCallback<?>) inv.getArgument(0)).doInTransaction(null));
        service = new TradingService(orderRepository, tradeRepository, accountRepository, positionRepository,
                instrumentRepository, idempotencyKeyRepository, outboxRepository, tx, new ObjectMapper(),
                new TradeBroadcastPublisher(), playerRepository, new SimpleMeterRegistry());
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
                io.lolance.exchange.domain.enums.OrderStatus.OPEN, 1L, java.time.Instant.now(), java.time.Instant.now())));
        assertThatThrownBy(() -> service.cancelOrder(player, orderId))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).status().value()).isIn(403, 404));
    }
}
