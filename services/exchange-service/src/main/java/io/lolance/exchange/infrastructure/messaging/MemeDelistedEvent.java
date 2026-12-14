package io.lolance.exchange.infrastructure.messaging;

import java.util.UUID;

public record MemeDelistedEvent(
        UUID eventId,
        String occurredAt,
        Integer schemaVersion,
        UUID memeId,
        String ticker,
        String reason,
        UUID newsId
) {}
