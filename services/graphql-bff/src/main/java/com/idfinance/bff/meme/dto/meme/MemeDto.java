package com.idfinance.bff.meme.dto.meme;

import com.idfinance.bff.core.domain.ForecastDirection;
import com.idfinance.bff.core.domain.MemeSource;
import com.idfinance.bff.core.domain.MemeStatus;
import com.idfinance.bff.core.domain.TrendPhase;

import java.util.Set;
import java.util.UUID;

public record MemeDto(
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
        Long commentsCount,
        double forecastScore,
        ForecastDirection forecastDirection,
        Set<String> tags,
        String createdAt,
        String updatedAt
) {
    public MemeDto {
        if (commentsCount == null) {
            commentsCount = 0L;
        }
        imageUrl = normalizeImageUrl(imageUrl, id);
    }

    private static String normalizeImageUrl(String url, UUID memeId) {
        if (url == null || memeId == null) {
            return url;
        }
        try {
            var parsed = java.net.URI.create(url);
            if (parsed.getPath() != null && parsed.getPath().startsWith("/api/v1/memes/")) {
                return "/api/v1/memes/" + memeId + "/image";
            }
        } catch (Exception ignored) {
            // Relative or non-HTTP URL: leave unchanged.
        }
        return url;
    }
}
