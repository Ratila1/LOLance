package com.lolance.memeservice.dto;

import com.lolance.memeservice.model.enums.NewsType;

import java.time.Instant;
import java.util.UUID;

public record NewsResponse(
    UUID newsId,
    String externalMemeId,
    UUID memeId,
    String ticker,
    NewsType newsType,
    String headline,
    String description,
    Instant publishedAt
) {
}
