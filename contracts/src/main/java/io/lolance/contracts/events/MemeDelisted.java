package io.lolance.contracts.events;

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
    public enum DelistReason { BANNED, MANUAL }
}