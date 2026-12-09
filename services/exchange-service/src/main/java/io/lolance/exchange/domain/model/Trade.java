package io.lolance.exchange.domain.model;

import io.lolance.exchange.domain.enums.TradeKind;

import java.time.Instant;
import java.util.UUID;

public record Trade(
        UUID id,
        String ticker,
        long sequence,
        long priceMinor,
        long quantity,
        UUID buyerId,
        UUID sellerId,
        UUID buyOrderId,
        UUID sellOrderId,
        TradeKind kind,
        Instant executedAt
) {
}
