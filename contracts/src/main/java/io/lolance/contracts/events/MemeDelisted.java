package io.lolance.contracts.events;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.time.Instant;
import java.util.UUID;

@JsonIgnoreProperties(ignoreUnknown = true)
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

    public static MemeDelisted of(UUID memeId, String ticker, DelistReason reason, UUID newsId) {
        return new MemeDelisted(UUID.randomUUID(), Instant.now(), 1, memeId, ticker, reason, newsId);
    }
}
