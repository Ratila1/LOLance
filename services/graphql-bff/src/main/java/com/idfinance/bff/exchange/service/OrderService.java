package com.idfinance.bff.exchange.service;

import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.exchange.dto.order.OrderBookDto;
import com.idfinance.bff.exchange.dto.order.OrderDto;
import com.idfinance.bff.exchange.dto.order.PlaceOrderRequest;

import java.util.List;
import java.util.UUID;

public interface OrderService {
    OrderBookDto getOrderBook(String ticker, int depth);

    OrderDto placeOrder(AuthContext auth, PlaceOrderRequest request, String idempotencyKey);

    List<OrderDto> getMyOrders(AuthContext auth, String status, String ticker, int page, int size);

    OrderDto getOrder(AuthContext auth, UUID orderId);

    OrderDto cancelOrder(AuthContext auth, UUID orderId);
}
