package com.idfinance.bff.market_data.service.impl;

import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.market_data.client.CandleClient;
import com.idfinance.bff.market_data.dto.candle.CandleDto;
import com.idfinance.bff.market_data.service.CandleService;
import com.idfinance.bff.market_data.validator.MarketDataRequestValidator;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
@RequiredArgsConstructor
public class DefaultCandleService implements CandleService {

    private final CandleClient candleClient;
    private final MarketDataRequestValidator validator;

    @Override
    @CircuitBreaker(name = "market-data-service")
    @Retry(name = "market-data-service")
    public List<CandleDto> getCandles(AuthContext auth, String ticker, String interval, String from, String to, int limit) {
        validator.validateCandles(ticker, interval, from, to, limit);
        return candleClient.getCandles(
                auth.normalizedBearer(),
                auth.apiKey(),
                ticker,
                interval,
                from,
                to,
                limit
        );
    }
}
