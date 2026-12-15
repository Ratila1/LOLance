package com.lolance.memeservice.integration.hypenews;

import com.lolance.memeservice.model.enums.NewsType;

import java.time.Instant;
import java.util.UUID;

public record HypeNewsItemDto(
    UUID newsId,
    String externalMemeId,
    NewsType type,
    String headline,
    String description,
    Instant publishedAt
) {
}
