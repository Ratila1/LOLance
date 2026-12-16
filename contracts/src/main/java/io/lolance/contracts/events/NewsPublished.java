package io.lolance.contracts.events;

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

    public enum NewsType { BANNED, TRENDING, MENTIONED }
}
