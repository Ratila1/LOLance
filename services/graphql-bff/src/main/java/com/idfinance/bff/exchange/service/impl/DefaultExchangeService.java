package com.idfinance.bff.exchange.service.impl;

import com.idfinance.bff.core.validator.ExchangeRequestValidator;
import com.idfinance.bff.exchange.client.ExchangeClient;
import com.idfinance.bff.exchange.dto.auth.ApiKeyResponse;
import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.exchange.dto.instrument.CreateInstrumentRequest;
import com.idfinance.bff.exchange.dto.instrument.InstrumentDto;
import com.idfinance.bff.exchange.dto.player.CreatePlayerRequest;
import com.idfinance.bff.exchange.dto.player.PlayerMeDto;
import com.idfinance.bff.exchange.dto.portfolio.PortfolioDto;
import com.idfinance.bff.exchange.dto.portfolio.PortfolioReconcileEntryDto;
import com.idfinance.bff.exchange.dto.quote.QuoteDto;
import com.idfinance.bff.exchange.dto.trade.TradeDto;
import com.idfinance.bff.exchange.service.ExchangeService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;

import java.util.UUID;

@Service
@RequiredArgsConstructor
public class DefaultExchangeService implements ExchangeService {

    private final ExchangeClient exchangeClient;
    private final ExchangeRequestValidator validator;

    @Override
    public List<QuoteDto> getQuotes() {
        return exchangeClient.getQuotes();
    }

    @Override
    public List<TradeDto> getTrades(AuthContext auth, String ticker, boolean mine, int page, int size) {
        if (ticker != null && !ticker.isBlank()) {
            validator.validateTicker(ticker);
        }
        return exchangeClient.getTrades(auth.normalizedBearer(), auth.apiKey(), ticker, mine, page, size);
    }

    @Override
    public PortfolioDto getPortfolio(AuthContext auth) {
        return exchangeClient.getPortfolio(auth.normalizedBearer(), auth.apiKey());
    }

    @Override
    public PlayerMeDto getMe(AuthContext auth) {
        return exchangeClient.getMe(auth.normalizedBearer(), auth.apiKey());
    }

    @Override
    public ApiKeyResponse createPlayer(String adminToken, CreatePlayerRequest request) {
        return exchangeClient.createPlayer(adminToken, request);
    }

    @Override
    public ApiKeyResponse rotatePlayerApiKey(String adminToken, UUID playerId) {
        return exchangeClient.rotatePlayerApiKey(adminToken, playerId);
    }

    @Override
    public InstrumentDto registerInstrument(String adminToken, CreateInstrumentRequest request) {
        validator.validateTicker(request.ticker());
        return exchangeClient.registerInstrument(adminToken, request);
    }

    @Override
    public List<PortfolioReconcileEntryDto> reconcilePortfolios(String internalToken) {
        return exchangeClient.reconcilePortfolios(internalToken);
    }
}