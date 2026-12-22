package com.idfinance.bff.market_data.service.impl;

import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.market_data.client.LeaderboardClient;
import com.idfinance.bff.market_data.dto.leaderboard.LeaderboardDto;
import com.idfinance.bff.market_data.service.LeaderboardService;
import com.idfinance.bff.market_data.validator.MarketDataRequestValidator;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class DefaultLeaderboardService implements LeaderboardService {

    private final LeaderboardClient leaderboardClient;
    private final MarketDataRequestValidator validator;

    @Override
    @CircuitBreaker(name = "market-data-service")
    @Retry(name = "market-data-service")
    public LeaderboardDto getLeaderboard(AuthContext auth, int limit) {
        validator.validateLeaderboard(limit);
        return leaderboardClient.getLeaderboard(
                auth.normalizedBearer(),
                auth.apiKey(),
                limit
        );
    }
}
