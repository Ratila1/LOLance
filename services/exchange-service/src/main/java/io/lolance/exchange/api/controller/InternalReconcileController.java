package io.lolance.exchange.api.controller;

import io.lolance.exchange.api.dto.ExchangeDtos;
import io.lolance.exchange.application.core.TradingService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
public class InternalReconcileController {
    private final TradingService tradingService;

    public InternalReconcileController(TradingService tradingService) {
        this.tradingService = tradingService;
    }

    @GetMapping("/internal/reconcile/portfolios")
    public List<ExchangeDtos.PortfolioReconcileEntry> reconcilePortfolios() {
        return tradingService.reconcilePortfolios();
    }
}
