package com.idfinance.bff.meme.dto.meme;

import com.idfinance.bff.core.domain.ForecastDirection;
import com.idfinance.bff.core.domain.TrendPhase;

import java.util.List;
import java.util.UUID;

public record MemeAnalyticsDto(
        UUID memeId,
        String ticker,
        long viewsCount,
        long likesCount,
        long repostsCount,
        Long commentsCount,
        double viralityScore,
        TrendPhase trendPhase,
        double forecastScore,
        ForecastDirection forecastDirection,
        List<ViralitySnapshotDto> history
) {
    public MemeAnalyticsDto {
        if (commentsCount == null) {
            commentsCount = 0L;
        }
    }
}
