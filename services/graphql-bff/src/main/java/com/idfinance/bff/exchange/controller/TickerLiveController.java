package com.idfinance.bff.exchange.controller;

import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.exchange.dto.order.OrderBookDto;
import com.idfinance.bff.exchange.dto.order.TickerLive;
import com.idfinance.bff.exchange.dto.trade.TradeDto;
import com.idfinance.bff.exchange.service.OrderService;
import com.idfinance.bff.exchange.service.TradesService;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.graphql.data.method.annotation.Argument;
import org.springframework.graphql.data.method.annotation.ContextValue;
import org.springframework.graphql.data.method.annotation.QueryMapping;
import org.springframework.graphql.data.method.annotation.SchemaMapping;
import org.springframework.stereotype.Controller;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

import static com.idfinance.bff.core.util.AuthUtil.safeAuth;

@Controller
public class TickerLiveController {

    private final OrderService orderService;
    private final TradesService tradesService;
    private final Executor taskExecutor;

    public TickerLiveController(
            OrderService orderService,
            TradesService tradesService,
            @Qualifier("bffTaskExecutor") Executor taskExecutor
    ) {
        this.orderService = orderService;
        this.tradesService = tradesService;
        this.taskExecutor = taskExecutor;
    }

    @QueryMapping
    public TickerLive tickerLive(
            @Argument String ticker,
            @Argument int depth,
            @Argument int tradeSize
    ) {
        return new TickerLive(ticker, depth, tradeSize);
    }

    @SchemaMapping(typeName = "TickerLive", field = "orderBook")
    public CompletableFuture<OrderBookDto> orderBook(TickerLive live) {
        return CompletableFuture.supplyAsync(
                () -> orderService.getOrderBook(live.ticker(), live.depth()),
                taskExecutor
        );
    }

    @SchemaMapping(typeName = "TickerLive", field = "trades")
    public CompletableFuture<List<TradeDto>> trades(
            TickerLive live,
            @ContextValue(name = "authContext", required = false) AuthContext auth
    ) {
        return CompletableFuture.supplyAsync(
                () -> tradesService.getTrades(
                        safeAuth(auth),
                        live.ticker(),
                        false,
                        0,
                        live.tradeSize()
                ),
                taskExecutor
        );
    }
}
