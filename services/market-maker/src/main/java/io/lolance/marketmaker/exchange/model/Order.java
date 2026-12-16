package io.lolance.marketmaker.exchange.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Order as returned by the exchange contract. Fields are nullable-tolerant on purpose: the bot
 * must keep working when optional fields (price of MARKET orders, avg fill price) are null.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record Order(
        String orderId,
        String ticker,
        Side side,
        OrderType type,
        Long quantity,
        Long priceMinor,
        Long filledQuantity,
        Long avgFillPriceMinor,
        String status,
        String createdAt,
        String updatedAt
) {

    public static final String STATUS_OPEN = "OPEN";
    public static final String STATUS_PARTIALLY_FILLED = "PARTIALLY_FILLED";
    public static final String STATUS_FILLED = "FILLED";

    /** Resting orders that still consume the book: {@code OPEN} and {@code PARTIALLY_FILLED}. */
    public boolean isOpen() {
        return STATUS_OPEN.equals(status) || STATUS_PARTIALLY_FILLED.equals(status);
    }

    public long filled() {
        return filledQuantity == null ? 0L : Math.max(0L, filledQuantity);
    }

    public long priceOrZero() {
        return priceMinor == null ? 0L : priceMinor;
    }
}
