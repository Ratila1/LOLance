package com.idfinance.bff.market_data.service.impl;

import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.market_data.client.MoversClient;
import com.idfinance.bff.market_data.dto.movers.MoversDto;
import com.idfinance.bff.market_data.service.MoversService;
import com.idfinance.bff.market_data.validator.MarketDataRequestValidator;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class DefaultMoversService implements MoversService {

    private final MoversClient moversClient;
    private final MarketDataRequestValidator validator;

    @Override
    @CircuitBreaker(name = "market-data-service")
    @Retry(name = "market-data-service")
    public MoversDto getTopMovers(AuthContext auth, String window, String by, int limit, int offset) {
        validator.validateTopMovers(window, by, limit, offset);
        return moversClient.getTopMovers(
                auth.normalizedBearer(),
                auth.apiKey(),
                window,
                by,
                limit,
                offset
        );
    }
}
