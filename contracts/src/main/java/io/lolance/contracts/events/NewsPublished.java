package io.lolance.contracts.events;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.time.Instant;
import java.util.UUID;

@JsonIgnoreProperties(ignoreUnknown = true)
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
    public enum NewsType { BANNED, TRENDING, MENTIONED }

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
