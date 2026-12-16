package com.idfinance.bff.exchange.service;

import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.exchange.dto.portfolio.PortfolioDto;
import com.idfinance.bff.exchange.dto.portfolio.PortfolioReconcileEntryDto;

import java.util.List;

public interface PortfolioService {
    PortfolioDto getPortfolio(AuthContext auth);

    List<PortfolioReconcileEntryDto> reconcilePortfolios(String internalToken);
}
