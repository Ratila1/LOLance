package com.idfinance.bff.exchange.controller;

import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.exchange.dto.order.OrderBookDto;
import com.idfinance.bff.exchange.dto.order.OrderDto;
import com.idfinance.bff.exchange.dto.order.PlaceOrderInput;
import com.idfinance.bff.exchange.dto.order.PlaceOrderRequest;
import com.idfinance.bff.exchange.service.OrderService;
import lombok.RequiredArgsConstructor;
import org.springframework.graphql.data.method.annotation.Argument;
import org.springframework.graphql.data.method.annotation.ContextValue;
import org.springframework.graphql.data.method.annotation.MutationMapping;
import org.springframework.graphql.data.method.annotation.QueryMapping;
import org.springframework.stereotype.Controller;

import java.util.List;
import java.util.UUID;

import static com.idfinance.bff.core.util.AuthUtil.safeAuth;

@Controller
@RequiredArgsConstructor
public class OrderController {

    private final OrderService orderService;

    @QueryMapping
    public OrderBookDto orderBook(@Argument String ticker, @Argument int depth) {
        return orderService.getOrderBook(ticker, depth);
    }

    @QueryMapping
    public List<OrderDto> myOrders(
            @ContextValue(name = "authContext", required = false) AuthContext auth,
            @Argument String status,
            @Argument String ticker,
            @Argument int page,
            @Argument int size
    ) {
        return orderService.getMyOrders(safeAuth(auth), status, ticker, page, size);
    }

    @QueryMapping
    public OrderDto order(
            @ContextValue(name = "authContext", required = false) AuthContext auth,
            @Argument UUID orderId
    ) {
        return orderService.getOrder(safeAuth(auth), orderId);
    }

    @MutationMapping
    public OrderDto placeOrder(
            @ContextValue(name = "authContext", required = false) AuthContext auth,
            @Argument PlaceOrderInput input
    ) {
        PlaceOrderRequest request = new PlaceOrderRequest(
                input.ticker(),
                input.side().name(),
                input.type().name(),
                input.quantity(),
                input.priceMinor()
        );
        return orderService.placeOrder(safeAuth(auth), request, input.idempotencyKey());
    }

    @MutationMapping
    public OrderDto cancelOrder(
            @ContextValue(name = "authContext", required = false) AuthContext auth,
            @Argument UUID orderId
    ) {
        return orderService.cancelOrder(safeAuth(auth), orderId);
    }
}