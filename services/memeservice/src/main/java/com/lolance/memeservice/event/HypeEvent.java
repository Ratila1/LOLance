package com.lolance.memeservice.event;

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

    public static HypeEvent of(
        UUID memeId,
        String ticker,
        ReactionType reactionType,
        long count,
        String source
    ) {
        return new HypeEvent(
            UUID.randomUUID(),
            Instant.now(),
            1,
            memeId,
            ticker,
            reactionType,
            count,
            source
        );
    }
}
