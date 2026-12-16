package io.lolance.notification.domain;

import io.lolance.contracts.events.TradeExecuted;
import java.time.Instant;
import java.util.UUID;

public record TradeEvent(
        UUID eventId,
        UUID tradeId,
        String ticker,
        long priceMinor,
        long quantity,
        UUID buyerId,
        UUID sellerId,
        UUID buyOrderId,
        UUID sellOrderId,
        TradeExecuted.TradeKind kind,
        Instant occurredAt
) {}