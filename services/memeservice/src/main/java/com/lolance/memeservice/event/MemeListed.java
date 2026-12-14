package com.lolance.memeservice.event;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record MemeListed(
    UUID eventId,
    Instant occurredAt,
    int schemaVersion,
    UUID memeId,
    String ticker,
    String title,
    String imageUrl,
    List<String> tags,
    long initialPriceMinor,
    long totalShares
) implements MemexEvent {

    public static final long DEFAULT_INITIAL_PRICE_MINOR = 1000L;
    public static final long DEFAULT_TOTAL_SHARES = 10_000L;

    public static MemeListed of(
        UUID memeId,
        String ticker,
        String title,
        String imageUrl,
        List<String> tags,
        long initialPriceMinor
    ) {
        return new MemeListed(
            UUID.randomUUID(),
            Instant.now(),
            1,
            memeId,
            ticker,
            title,
            imageUrl,
            tags,
            initialPriceMinor,
            DEFAULT_TOTAL_SHARES
        );
    }
}
