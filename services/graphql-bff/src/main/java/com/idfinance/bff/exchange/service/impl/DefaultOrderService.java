package com.idfinance.bff.exchange.service.impl;

import com.idfinance.bff.core.validator.ExchangeRequestValidator;
import com.idfinance.bff.exchange.client.OrderClient;
import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.exchange.dto.order.OrderBookDto;
import com.idfinance.bff.exchange.dto.order.OrderDto;
import com.idfinance.bff.exchange.dto.order.PlaceOrderRequest;
import com.idfinance.bff.exchange.service.OrderService;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class DefaultOrderService implements OrderService {

    private final OrderClient orderClient;
    private final ExchangeRequestValidator validator;

    @Override
    @CircuitBreaker(name = "exchange-service")
    @Retry(name = "exchange-service")
    public OrderBookDto getOrderBook(String ticker, int depth) {
        validator.validateTicker(ticker);
        return orderClient.getOrderBook(ticker, depth);
    }

    @Override
    @CircuitBreaker(name = "exchange-service")
    @Retry(name = "exchange-service")
    public OrderDto placeOrder(AuthContext auth, PlaceOrderRequest request) {
        validator.validatePlaceOrder(request);
        ResponseEntity<OrderDto> response = orderClient.placeOrder(
                auth.normalizedBearer(),
                auth.apiKey(),
                request.idempotencyKey(),
                request
        );
        return response != null ? response.getBody() : null;
    }

    @Override
    @CircuitBreaker(name = "exchange-service")
    @Retry(name = "exchange-service")
    public List<OrderDto> getMyOrders(AuthContext auth, String status, String ticker, int page, int size) {
        if (ticker != null && !ticker.isBlank()) {
            validator.validateTicker(ticker);
        }
        return orderClient.getMyOrders(auth.normalizedBearer(), auth.apiKey(), status, ticker, page, size);
    }

    @Override
    @CircuitBreaker(name = "exchange-service")
    @Retry(name = "exchange-service")
    public OrderDto getOrder(AuthContext auth, UUID orderId) {
        return orderClient.getOrder(auth.normalizedBearer(), auth.apiKey(), orderId);
    }

    @Override
    @CircuitBreaker(name = "exchange-service")
    @Retry(name = "exchange-service")
    public OrderDto cancelOrder(AuthContext auth, UUID orderId) {
        return orderClient.cancelOrder(auth.normalizedBearer(), auth.apiKey(), orderId);
    }
}
