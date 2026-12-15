package io.lolance.contracts.events;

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
) implements MemexEvent {}