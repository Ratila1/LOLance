package com.idfinance.bff.exchange.service.impl;

import com.idfinance.bff.core.validator.ExchangeRequestValidator;
import com.idfinance.bff.exchange.client.TradesClient;
import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.exchange.dto.trade.TradeDto;
import com.idfinance.bff.exchange.service.TradesService;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
@RequiredArgsConstructor
public class DefaultTradesService implements TradesService {

    private final TradesClient tradesClient;
    private final ExchangeRequestValidator validator;

    @Override
    @CircuitBreaker(name = "exchange-service")
    @Retry(name = "exchange-service")
    public List<TradeDto> getTrades(AuthContext auth, String ticker, boolean mine, int page, int size) {
        if (ticker != null && !ticker.isBlank()) {
            validator.validateTicker(ticker);
        }
        return tradesClient.getTrades(auth.normalizedBearer(), auth.apiKey(), ticker, mine, page, size);
    }
}
