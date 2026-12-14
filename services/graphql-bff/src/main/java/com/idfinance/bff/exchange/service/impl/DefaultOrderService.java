package com.idfinance.bff.exchange.service.impl;

import com.idfinance.bff.core.domain.OrderSide;
import com.idfinance.bff.core.domain.OrderType;
import com.idfinance.bff.core.validator.ExchangeRequestValidator;
import com.idfinance.bff.exchange.client.ExchangeClient;
import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.exchange.dto.order.OrderBookDto;
import com.idfinance.bff.exchange.dto.order.OrderDto;
import com.idfinance.bff.exchange.dto.order.PlaceOrderInput;
import com.idfinance.bff.exchange.dto.order.PlaceOrderRequest;
import com.idfinance.bff.exchange.service.OrderService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class DefaultOrderService implements OrderService {

    private final ExchangeClient exchangeClient;
    private final ExchangeRequestValidator validator;

    @Override
    public OrderBookDto getOrderBook(String ticker, int depth) {
        validator.validateTicker(ticker);
        return exchangeClient.getOrderBook(ticker, depth);
    }

    @Override
    public OrderDto placeOrder(AuthContext auth, PlaceOrderRequest request, String idempotencyKey) {
        validator.validatePlaceOrder(
                new PlaceOrderInput(
                        request.ticker(),
                        OrderSide.valueOf(request.side()),
                        OrderType.valueOf(request.type()),
                        request.quantity(),
                        request.priceMinor(),
                        idempotencyKey
                ),
                idempotencyKey
        );
        ResponseEntity<OrderDto> response = exchangeClient.placeOrder(
                auth.normalizedBearer(),
                auth.apiKey(),
                idempotencyKey,
                request
        );
        return response != null ? response.getBody() : null;
    }

    @Override
    public List<OrderDto> getMyOrders(AuthContext auth, String status, String ticker, int page, int size) {
        if (ticker != null && !ticker.isBlank()) {
            validator.validateTicker(ticker);
        }
        return exchangeClient.getMyOrders(auth.normalizedBearer(), auth.apiKey(), status, ticker, page, size);
    }

    @Override
    public OrderDto getOrder(AuthContext auth, UUID orderId) {
        return exchangeClient.getOrder(auth.normalizedBearer(), auth.apiKey(), orderId);
    }

    @Override
    public OrderDto cancelOrder(AuthContext auth, UUID orderId) {
        return exchangeClient.cancelOrder(auth.normalizedBearer(), auth.apiKey(), orderId);
    }
}