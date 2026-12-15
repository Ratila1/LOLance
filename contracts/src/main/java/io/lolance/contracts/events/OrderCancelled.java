package io.lolance.contracts.events;

import java.time.Instant;
import java.util.UUID;

public record OrderCancelled(
        UUID eventId,
        Instant occurredAt,
        int schemaVersion,
        UUID orderId,
        UUID playerId,
        String ticker,
        long remainingQuantity,
        CancelReason reason
) implements MemexEvent {
    public enum CancelReason { USER, DELISTED, MARKET_REMAINDER, SYSTEM }
}