package com.idfinance.bff.market_data.client;

import com.idfinance.bff.market_data.dto.leaderboard.LeaderboardDto;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;

@HttpExchange
public interface LeaderboardClient {

    @GetExchange("/api/leaderboard")
    LeaderboardDto getLeaderboard(
            @RequestHeader(value = "Authorization", required = false) String bearerToken,
            @RequestHeader(value = "X-API-Key", required = false) String apiKey,
            @RequestParam(value = "limit", defaultValue = "50") int limit
    );
}
