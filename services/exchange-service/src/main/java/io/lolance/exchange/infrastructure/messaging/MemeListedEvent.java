package io.lolance.exchange.infrastructure.messaging;

import java.util.UUID;

public record MemeListedEvent(
        UUID eventId,
        String occurredAt,
        Integer schemaVersion,
        UUID memeId,
        String ticker,
        String title,
        String imageUrl,
        java.util.List<String> tags,
        Long initialPriceMinor,
        Long totalShares
) {}
