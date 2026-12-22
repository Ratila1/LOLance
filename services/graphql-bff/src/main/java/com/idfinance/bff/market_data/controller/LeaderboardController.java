package com.idfinance.bff.market_data.controller;

import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.market_data.dto.leaderboard.LeaderboardDto;
import com.idfinance.bff.market_data.service.LeaderboardService;
import lombok.RequiredArgsConstructor;
import org.springframework.graphql.data.method.annotation.Argument;
import org.springframework.graphql.data.method.annotation.ContextValue;
import org.springframework.graphql.data.method.annotation.QueryMapping;
import org.springframework.stereotype.Controller;

import static com.idfinance.bff.core.util.AuthUtil.safeAuth;

@Controller
@RequiredArgsConstructor
public class LeaderboardController {

    private final LeaderboardService leaderboardService;

    @QueryMapping
    public LeaderboardDto marketLeaderboard(
            @ContextValue(name = "authContext", required = false) AuthContext auth,
            @Argument int limit
    ) {
        return leaderboardService.getLeaderboard(safeAuth(auth), limit);
    }
}
