package io.lolance.exchange.domain.model;

import java.util.UUID;

public record Position(
        UUID playerId,
        String ticker,
        long quantity,
        long reservedQuantity,
        long avgPriceMinor
) {
    public long availableQuantity() {
        return quantity - reservedQuantity;
    }
}
