package com.idfinance.bff.market_data.service.impl;

import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.market_data.client.MarketQuoteClient;
import com.idfinance.bff.market_data.dto.quote.MarketQuoteDto;
import com.idfinance.bff.market_data.service.MarketQuoteService;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
@RequiredArgsConstructor
public class DefaultMarketQuoteService implements MarketQuoteService {

    private final MarketQuoteClient marketQuoteClient;

    @Override
    @CircuitBreaker(name = "market-data-service")
    @Retry(name = "market-data-service")
    public List<MarketQuoteDto> getQuotes(AuthContext auth) {
        return marketQuoteClient.getQuotes(auth.apiKey());
    }
}
