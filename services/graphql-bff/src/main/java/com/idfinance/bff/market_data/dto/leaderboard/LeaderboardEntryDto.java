package com.idfinance.bff.market_data.dto.leaderboard;

import java.util.UUID;

public record LeaderboardEntryDto(
        int rank,
        UUID playerId,
        String displayName,
        long portfolioValueMinor,
        long cashMinor,
        long positionsValueMinor
) {
}
