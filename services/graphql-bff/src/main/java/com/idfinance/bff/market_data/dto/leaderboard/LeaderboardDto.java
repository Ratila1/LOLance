package com.idfinance.bff.market_data.dto.leaderboard;

import java.util.List;

public record LeaderboardDto(
        String asOf,
        List<LeaderboardEntryDto> entries
) {
}
