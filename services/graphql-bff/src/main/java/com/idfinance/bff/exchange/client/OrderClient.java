package com.idfinance.bff.exchange.client;

import com.idfinance.bff.exchange.dto.order.OrderBookDto;
import com.idfinance.bff.exchange.dto.order.OrderDto;
import com.idfinance.bff.exchange.dto.order.PlaceOrderRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.DeleteExchange;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;
import org.springframework.web.service.annotation.PostExchange;

import java.util.List;
import java.util.UUID;

@HttpExchange
public interface OrderClient {

    @GetExchange("/api/orderbook/{ticker}")
    OrderBookDto getOrderBook(
            @PathVariable("ticker") String ticker,
            @RequestParam(value = "depth", defaultValue = "10") int depth
    );

    @PostExchange("/api/orders")
    ResponseEntity<OrderDto> placeOrder(
            @RequestHeader(value = "Authorization", required = false) String bearerToken,
            @RequestHeader(value = "X-API-Key", required = false) String apiKey,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody PlaceOrderRequest request
    );

    @GetExchange("/api/orders")
    List<OrderDto> getMyOrders(
            @RequestHeader(value = "Authorization", required = false) String bearerToken,
            @RequestHeader(value = "X-API-Key", required = false) String apiKey,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "ticker", required = false) String ticker,
            @RequestParam(value = "page", defaultValue = "0") int page,
            @RequestParam(value = "size", defaultValue = "20") int size
    );

    @GetExchange("/api/orders/{orderId}")
    OrderDto getOrder(
            @RequestHeader(value = "Authorization", required = false) String bearerToken,
            @RequestHeader(value = "X-API-Key", required = false) String apiKey,
            @PathVariable("orderId") UUID orderId
    );

    @DeleteExchange("/api/orders/{orderId}")
    OrderDto cancelOrder(
            @RequestHeader(value = "Authorization", required = false) String bearerToken,
            @RequestHeader(value = "X-API-Key", required = false) String apiKey,
            @PathVariable("orderId") UUID orderId
    );
}