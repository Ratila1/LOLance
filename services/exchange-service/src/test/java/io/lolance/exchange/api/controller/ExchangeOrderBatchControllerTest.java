package io.lolance.exchange.api.controller;

import io.lolance.exchange.api.dto.ExchangeDtos;
import io.lolance.exchange.application.core.TradingService;
import io.lolance.exchange.domain.enums.PlayerKind;
import io.lolance.exchange.domain.enums.PlayerStatus;
import io.lolance.exchange.domain.model.Player;
import io.lolance.exchange.infrastructure.persistence.PlayerRepository;
import io.lolance.exchange.infrastructure.security.PlayerPrincipal;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ExchangeOrderBatchControllerTest {

    @Test
    void batchPlaceDelegatesAllItemsToTradingServiceWithTheAuthenticatedPlayer() {
        TradingService trading = mock(TradingService.class);
        PlayerRepository players = mock(PlayerRepository.class);
        ExchangeController controller = new ExchangeController(trading, players);
        UUID playerId = UUID.randomUUID();
        PlayerPrincipal principal = new PlayerPrincipal(playerId, "mm@example.com", "MARKET_MAKER", "mm");
        when(players.findById(playerId)).thenReturn(Optional.of(new Player(
                playerId, "mm", PlayerKind.MARKET_MAKER, PlayerStatus.ACTIVE, null, null,
                Instant.now(), Instant.now())));
        UUID orderId = UUID.randomUUID();
        ExchangeDtos.OrderResponse order = new ExchangeDtos.OrderResponse(
                orderId, "PEPE", io.lolance.exchange.domain.enums.OrderSide.BUY,
                io.lolance.exchange.domain.enums.OrderType.LIMIT, 1, 100L, 0, null,
                io.lolance.exchange.domain.enums.OrderStatus.OPEN, null,
                Instant.now(), Instant.now());
        ExchangeDtos.BatchPlaceOrderItem item = new ExchangeDtos.BatchPlaceOrderItem(
                "key-1", new ExchangeDtos.PlaceOrderRequest("PEPE",
                io.lolance.exchange.domain.enums.OrderSide.BUY,
                io.lolance.exchange.domain.enums.OrderType.LIMIT, 1, 100L));
        ExchangeDtos.BatchPlaceItemResult result =
                new ExchangeDtos.BatchPlaceItemResult(0, true, order, null, null);
        when(trading.placeOrdersBatch(eq(playerId), anyList())).thenReturn(List.of(result));

        var response = controller.placeOrdersBatch(principal,
                new ExchangeDtos.BatchPlaceOrdersRequest(List.of(item)));

        assertThat(response).containsExactly(result);
        verify(trading).placeOrdersBatch(playerId, List.of(item));
    }

    @Test
    void batchCancelDelegatesAllOrderIdsToTradingServiceWithTheAuthenticatedPlayer() {
        TradingService trading = mock(TradingService.class);
        PlayerRepository players = mock(PlayerRepository.class);
        ExchangeController controller = new ExchangeController(trading, players);
        UUID playerId = UUID.randomUUID();
        PlayerPrincipal principal = new PlayerPrincipal(playerId, "mm@example.com", "MARKET_MAKER", "mm");
        when(players.findById(playerId)).thenReturn(Optional.of(new Player(
                playerId, "mm", PlayerKind.MARKET_MAKER, PlayerStatus.ACTIVE, null, null,
                Instant.now(), Instant.now())));
        UUID orderId = UUID.randomUUID();
        List<UUID> ids = List.of(orderId);
        ExchangeDtos.BatchCancelItemResult result =
                new ExchangeDtos.BatchCancelItemResult(orderId, true, null, null, null);
        when(trading.cancelOrdersBatch(eq(playerId), anyList())).thenReturn(List.of(result));

        var response = controller.cancelOrdersBatch(principal,
                new ExchangeDtos.BatchCancelOrdersRequest(ids));

        assertThat(response).containsExactly(result);
        verify(trading).cancelOrdersBatch(playerId, ids);
    }
}
