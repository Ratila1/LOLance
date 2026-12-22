package io.lolance.contracts.events;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.time.Instant;
import java.util.UUID;

@JsonIgnoreProperties(ignoreUnknown = true)
public record OrderPartiallyFilled(
        UUID eventId,
        Instant occurredAt,
        int schemaVersion,
        UUID orderId,
        UUID playerId,
        String ticker,
        OrderSide side,
        OrderType type,
        long quantity,
        Long priceMinor,
        long filledQuantity,
        OrderStatus status,
        String reason
) implements MemexEvent {
}
