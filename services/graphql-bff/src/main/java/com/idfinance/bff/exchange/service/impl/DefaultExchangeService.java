package com.idfinance.bff.exchange.service.impl;

import com.idfinance.bff.exchange.client.ExchangeClient;
import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.exchange.dto.player.PlayerMeDto;
import com.idfinance.bff.exchange.dto.portfolio.PortfolioDto;
import com.idfinance.bff.exchange.dto.quote.QuoteDto;
import com.idfinance.bff.exchange.dto.trade.TradeDto;
import com.idfinance.bff.exchange.service.ExchangeService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
@RequiredArgsConstructor
public class DefaultExchangeService implements ExchangeService {

    private final ExchangeClient exchangeClient;

    @Override
    public List<QuoteDto> getQuotes() {
        return exchangeClient.getQuotes();
    }

    @Override
    public List<TradeDto> getTrades(AuthContext auth, String ticker, boolean mine, int page, int size) {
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
}