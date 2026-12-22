package io.lolance.contracts.events;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@JsonIgnoreProperties(ignoreUnknown = true)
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

    public static final long DEFAULT_INITIAL_PRICE_MINOR = 1_000L;
    public static final long DEFAULT_TOTAL_SHARES = 10_000L;

    public static MemeListed of(
            UUID memeId,
            String ticker,
            String title,
            String imageUrl,
            List<String> tags,
            long initialPriceMinor
    ) {
        return of(memeId, ticker, title, imageUrl, tags, initialPriceMinor, DEFAULT_TOTAL_SHARES);
    }

    public static MemeListed of(
            UUID memeId,
            String ticker,
            String title,
            String imageUrl,
            List<String> tags,
            long initialPriceMinor,
            long totalShares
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
                totalShares
        );
    }
}
