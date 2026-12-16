package com.lolance.memeservice.event;

import com.lolance.memeservice.model.enums.DelistReason;

import java.time.Instant;
import java.util.UUID;

public record MemeDelisted(
    UUID eventId,
    Instant occurredAt,
    int schemaVersion,
    UUID memeId,
    String ticker,
    DelistReason reason,
    UUID newsId
) implements MemexEvent {

    public static MemeDelisted of(UUID memeId, String ticker, DelistReason reason, UUID newsId) {
        return new MemeDelisted(
            UUID.randomUUID(),
            Instant.now(),
            1,
            memeId,
            ticker,
            reason,
            newsId
        );
    }
}
