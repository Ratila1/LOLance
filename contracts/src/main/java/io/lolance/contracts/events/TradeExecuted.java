package io.lolance.contracts.events;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.time.Instant;
import java.util.UUID;

@JsonIgnoreProperties(ignoreUnknown = true)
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
) implements MemexEvent {
    public enum Side { BUY, SELL }
    public enum TradeKind { MATCH, DELISTING_SETTLEMENT }
}
