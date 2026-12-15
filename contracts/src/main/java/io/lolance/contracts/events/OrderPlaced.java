package io.lolance.contracts.events;

import java.time.Instant;
import java.util.UUID;

public record OrderPlaced(
        UUID eventId,
        Instant occurredAt,
        int schemaVersion,
        UUID orderId,
        UUID playerId,
        String ticker,
        Side side,
        OrderType type,
        long quantity,
        Long priceMinor
) implements MemexEvent {}

enum OrderType { LIMIT, MARKET }