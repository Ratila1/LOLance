package io.lolance.contracts.exchange;

public record TradeExecuted(
        String eventId,
        String eventType,
        int schemaVersion,
        String occurredAt,
        String tradeId,
        String ticker,
        long sequence,
        long priceMinor,
        long quantity,
        String buyerId,
        String sellerId,
        String buyOrderId,
        String sellOrderId,
        TradeKind kind
) {}
