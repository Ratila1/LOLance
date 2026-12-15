package com.lolance.memeservice.dto;

import com.lolance.memeservice.model.enums.ForecastDirection;
import com.lolance.memeservice.model.enums.MemeSource;
import com.lolance.memeservice.model.enums.MemeStatus;
import com.lolance.memeservice.model.enums.TrendPhase;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

public record MemeResponse(
    UUID id,
    String ticker,
    String title,
    String description,
    String imageUrl,
    String contentType,
    Long fileSizeBytes,
    MemeSource source,
    String sourceChannel,
    double viralityScore,
    TrendPhase trendPhase,
    MemeStatus status,
    long viewsCount,
    long likesCount,
    long repostsCount,
    long commentsCount,
    double forecastScore,
    ForecastDirection forecastDirection,
    Set<String> tags,
    Instant createdAt,
    Instant updatedAt
) {
}
