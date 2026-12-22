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
}
