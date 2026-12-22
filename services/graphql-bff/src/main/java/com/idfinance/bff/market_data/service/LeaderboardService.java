package com.idfinance.bff.market_data.service;

import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.market_data.dto.leaderboard.LeaderboardDto;

public interface LeaderboardService {
    LeaderboardDto getLeaderboard(AuthContext auth, int limit);
}
