package com.idfinance.bff.exchange.controller;

import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.exchange.dto.order.OrderDto;
import com.idfinance.bff.exchange.dto.portfolio.AccountSummary;
import com.idfinance.bff.exchange.dto.portfolio.PortfolioDto;
import com.idfinance.bff.exchange.dto.trade.TradeDto;
import com.idfinance.bff.exchange.service.OrderService;
import com.idfinance.bff.exchange.service.PortfolioService;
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
public class AccountSummaryController {

    private final PortfolioService portfolioService;
    private final OrderService orderService;
    private final TradesService tradesService;
    private final Executor taskExecutor;

    public AccountSummaryController(
            PortfolioService portfolioService,
            OrderService orderService,
            TradesService tradesService,
            @Qualifier("bffTaskExecutor") Executor taskExecutor
    ) {
        this.portfolioService = portfolioService;
        this.orderService = orderService;
        this.tradesService = tradesService;
        this.taskExecutor = taskExecutor;
    }

    @QueryMapping
    public AccountSummary accountSummary(
            @Argument String ordersStatus,
            @Argument int ordersSize,
            @Argument int tradesSize
    ) {
        return new AccountSummary(
                ordersStatus != null ? ordersStatus : "ALL",
                ordersSize,
                tradesSize
        );
    }

    @SchemaMapping(typeName = "AccountSummary", field = "portfolio")
    public CompletableFuture<PortfolioDto> portfolio(
            AccountSummary summary,
            @ContextValue(name = "authContext", required = false) AuthContext auth
    ) {
        return CompletableFuture.supplyAsync(
                () -> portfolioService.getPortfolio(safeAuth(auth)),
                taskExecutor
        );
    }

    @SchemaMapping(typeName = "AccountSummary", field = "orders")
    public CompletableFuture<List<OrderDto>> orders(
            AccountSummary summary,
            @ContextValue(name = "authContext", required = false) AuthContext auth
    ) {
        return CompletableFuture.supplyAsync(
                () -> orderService.getMyOrders(
                        safeAuth(auth),
                        summary.ordersStatus(),
                        null,
                        0,
                        summary.ordersSize()
                ),
                taskExecutor
        );
    }

    @SchemaMapping(typeName = "AccountSummary", field = "trades")
    public CompletableFuture<List<TradeDto>> trades(
            AccountSummary summary,
            @ContextValue(name = "authContext", required = false) AuthContext auth
    ) {
        return CompletableFuture.supplyAsync(
                () -> tradesService.getTrades(
                        safeAuth(auth),
                        null,
                        true,
                        0,
                        summary.tradesSize()
                ),
                taskExecutor
        );
    }
}
