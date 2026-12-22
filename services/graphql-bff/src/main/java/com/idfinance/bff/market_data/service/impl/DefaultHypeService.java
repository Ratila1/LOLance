package com.idfinance.bff.market_data.service.impl;

import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.market_data.client.HypeClient;
import com.idfinance.bff.market_data.dto.hype.HypeBatchDto;
import com.idfinance.bff.market_data.dto.hype.HypeDto;
import com.idfinance.bff.market_data.dto.hype.HypeSeriesDto;
import com.idfinance.bff.market_data.service.HypeService;
import com.idfinance.bff.market_data.validator.MarketDataRequestValidator;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
@RequiredArgsConstructor
public class DefaultHypeService implements HypeService {

    private final HypeClient hypeClient;
    private final MarketDataRequestValidator validator;

    @Override
    @CircuitBreaker(name = "market-data-service")
    @Retry(name = "market-data-service")
    public HypeDto getHype(AuthContext auth, String ticker, String window) {
        validator.validateHype(ticker, window);
        return hypeClient.getHype(auth.normalizedBearer(), auth.apiKey(), ticker, window);
    }

    @Override
    @CircuitBreaker(name = "market-data-service")
    @Retry(name = "market-data-service")
    public HypeBatchDto getHypeBatch(AuthContext auth, List<String> tickers, String window) {
        validator.validateWindow(window);
        String joinedTickers = validator.joinTickers(tickers);
        return hypeClient.getHypeBatch(auth.normalizedBearer(), auth.apiKey(), joinedTickers, window);
    }

    @Override
    @CircuitBreaker(name = "market-data-service")
    @Retry(name = "market-data-service")
    public HypeSeriesDto getHypeSeries(AuthContext auth, String ticker, String window, String step) {
        validator.validateHypeSeries(ticker, window, step);
        return hypeClient.getHypeSeries(auth.normalizedBearer(), auth.apiKey(), ticker, window, step);
    }
}
