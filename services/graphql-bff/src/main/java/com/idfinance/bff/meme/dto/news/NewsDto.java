package com.idfinance.bff.meme.dto.news;

import com.idfinance.bff.core.domain.NewsType;

import java.util.UUID;

public record NewsDto(
        UUID newsId,
        String externalMemeId,
        UUID memeId,
        String ticker,
        NewsType newsType,
        String headline,
        String description,
        String publishedAt
) {
}
