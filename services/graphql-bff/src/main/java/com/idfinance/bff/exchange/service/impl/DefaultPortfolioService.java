package com.idfinance.bff.exchange.service.impl;

import com.idfinance.bff.exchange.client.PortfolioClient;
import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.exchange.dto.portfolio.PortfolioDto;
import com.idfinance.bff.exchange.dto.portfolio.PortfolioReconcileEntryDto;
import com.idfinance.bff.exchange.service.PortfolioService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
@RequiredArgsConstructor
public class DefaultPortfolioService implements PortfolioService {

    private final PortfolioClient portfolioClient;

    @Override
    public PortfolioDto getPortfolio(AuthContext auth) {
        return portfolioClient.getPortfolio(auth.normalizedBearer(), auth.apiKey());
    }

    @Override
    public List<PortfolioReconcileEntryDto> reconcilePortfolios(String internalToken) {
        return portfolioClient.reconcilePortfolios(internalToken);
    }
}
