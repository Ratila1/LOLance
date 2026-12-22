package io.lolance.exchange.domain.model;

import io.lolance.exchange.domain.enums.OrderSide;
import io.lolance.exchange.domain.enums.OrderStatus;
import io.lolance.exchange.domain.enums.OrderType;

import java.time.Instant;
import java.util.UUID;

public record Order(
        UUID id,
        UUID playerId,
        String ticker,
        OrderSide side,
        OrderType type,
        long quantity,
        Long priceMinor,
        long filledQuantity,
        OrderStatus status,
        long seq,
        Instant createdAt,
        Instant updatedAt,
        String statusReason
) {
    public long remainingQuantity() {
        return quantity - filledQuantity;
    }

    public boolean isOpen() {
        return status == OrderStatus.OPEN || status == OrderStatus.PARTIALLY_FILLED;
    }
}
