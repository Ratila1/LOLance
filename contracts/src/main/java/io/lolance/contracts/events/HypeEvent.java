package io.lolance.contracts.events;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.time.Instant;
import java.util.UUID;

@JsonIgnoreProperties(ignoreUnknown = true)
public record HypeEvent(
        UUID eventId,
        Instant occurredAt,
        int schemaVersion,
        UUID memeId,
        String ticker,
        ReactionType reactionType,
        long count,
        String source
) implements MemexEvent {
    public enum ReactionType { VIEW, LIKE, REPOST }

    public static HypeEvent of(UUID memeId, String ticker, ReactionType reactionType, long count, String source) {
        return new HypeEvent(UUID.randomUUID(), Instant.now(), 1, memeId, ticker, reactionType, count, source);
    }
}
