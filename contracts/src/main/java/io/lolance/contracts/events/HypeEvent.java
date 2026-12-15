package io.lolance.contracts.events;

import java.time.Instant;
import java.util.UUID;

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
}