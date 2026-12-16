package com.lolance.memeservice.event;

import com.lolance.memeservice.model.enums.NewsType;

import java.time.Instant;
import java.util.UUID;

public record NewsPublished(
    UUID eventId,
    Instant occurredAt,
    int schemaVersion,
    UUID newsId,
    UUID memeId,
    String ticker,
    NewsType newsType,
    String headline,
    Instant publishedAt
) implements MemexEvent {

    public static NewsPublished of(
        UUID newsId,
        UUID memeId,
        String ticker,
        NewsType newsType,
        String headline,
        Instant publishedAt
    ) {
        return new NewsPublished(
            UUID.randomUUID(),
            Instant.now(),
            1,
            newsId,
            memeId,
            ticker,
            newsType,
            headline,
            publishedAt
        );
    }
}
