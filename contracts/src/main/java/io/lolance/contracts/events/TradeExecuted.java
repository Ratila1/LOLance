package io.lolance.contracts.events;

import java.time.Instant;
import java.util.UUID;

public record TradeExecuted(
        UUID eventId,
        Instant occurredAt,
        int schemaVersion,
        UUID tradeId,
        long sequence,
        String ticker,
        long priceMinor,
        long quantity,
        UUID buyerId,
        UUID sellerId,
        UUID buyOrderId,
        UUID sellOrderId,
        Side aggressorSide,
        TradeKind kind
) implements MemexEvent {}

enum Side { BUY, SELL }
enum TradeKind { MATCH, DELISTING_SETTLEMENT }