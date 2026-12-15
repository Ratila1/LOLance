package com.idfinance.bff.exchange.client;

import com.idfinance.bff.exchange.dto.portfolio.PortfolioDto;
import com.idfinance.bff.exchange.dto.portfolio.PortfolioReconcileEntryDto;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;

import java.util.List;

@HttpExchange
public interface PortfolioClient {

    @GetExchange("/api/portfolio")
    PortfolioDto getPortfolio(
            @RequestHeader(value = "Authorization", required = false) String bearerToken,
            @RequestHeader(value = "X-API-Key", required = false) String apiKey
    );

    @GetExchange("/api/internal/reconcile/portfolios")
    List<PortfolioReconcileEntryDto> reconcilePortfolios(
            @RequestHeader("X-Internal-Token") String internalToken
    );
}