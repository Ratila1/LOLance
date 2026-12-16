package io.lolance.contracts.exchange;

public record OrderPartiallyFilled(
        String eventId,
        String eventType,
        int schemaVersion,
        String occurredAt,
        String orderId,
        String playerId,
        String ticker,
        OrderSide side,
        OrderType type,
        long quantity,
        Long priceMinor,
        long filledQuantity,
        OrderStatus status,
        String reason
) {}
