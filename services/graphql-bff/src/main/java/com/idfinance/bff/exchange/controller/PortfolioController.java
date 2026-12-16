package com.idfinance.bff.exchange.controller;

import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.exchange.dto.portfolio.PortfolioDto;
import com.idfinance.bff.exchange.dto.portfolio.PortfolioReconcileEntryDto;
import com.idfinance.bff.exchange.service.PortfolioService;
import lombok.RequiredArgsConstructor;
import org.springframework.graphql.data.method.annotation.ContextValue;
import org.springframework.graphql.data.method.annotation.QueryMapping;
import org.springframework.stereotype.Controller;

import java.util.List;

import static com.idfinance.bff.core.util.AuthUtil.safeAuth;

@Controller
@RequiredArgsConstructor
public class PortfolioController {

    private final PortfolioService portfolioService;

    @QueryMapping
    public List<PortfolioReconcileEntryDto> reconcilePortfolios(
            @ContextValue(name = "internalToken", required = false) String internalToken
    ) {
        return portfolioService.reconcilePortfolios(internalToken);
    }

    @QueryMapping
    public PortfolioDto portfolio(
            @ContextValue(name = "authContext", required = false) AuthContext auth
    ) {
        return portfolioService.getPortfolio(safeAuth(auth));
    }
}