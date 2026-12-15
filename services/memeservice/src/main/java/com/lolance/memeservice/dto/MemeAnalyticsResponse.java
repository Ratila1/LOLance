package com.lolance.memeservice.dto;

import com.lolance.memeservice.model.enums.ForecastDirection;
import com.lolance.memeservice.model.enums.TrendPhase;

import java.util.List;
import java.util.UUID;

public record MemeAnalyticsResponse(
    UUID memeId,
    String ticker,
    long viewsCount,
    long likesCount,
    long repostsCount,
    long commentsCount,
    double viralityScore,
    TrendPhase trendPhase,
    double forecastScore,
    ForecastDirection forecastDirection,
    List<ViralitySnapshotResponse> history
) {
}
