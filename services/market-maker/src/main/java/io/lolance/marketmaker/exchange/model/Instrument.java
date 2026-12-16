package io.lolance.marketmaker.exchange.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Instrument as exposed by {@code GET /api/instruments} (contracts/openapi/exchange.yaml).
 *
 * <p>{@code initialPriceMinor} is not part of the published contract today; it is parsed when the
 * exchange starts exposing the listing price and is used as the fair-price base. Otherwise
 * {@code lastPriceMinor} is the only price available (documented in README.md).</p>
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record Instrument(
        String ticker,
        String memeId,
        String status,
        Long lastPriceMinor,
        Long totalShares,
        String listedAt,
        Long initialPriceMinor
) {

    public boolean isTrading() {
        return "TRADING".equalsIgnoreCase(status);
    }

    /**
     * Fair price base. The ADR fixes {@code base} to the listing price
     * ({@code initialPriceMinor}); the exchange contract currently only returns
     * {@code lastPriceMinor}, which is used as the best available substitute.
     */
    public long basePriceMinor() {
        if (initialPriceMinor != null && initialPriceMinor > 0) {
            return initialPriceMinor;
        }
        return lastPriceMinor == null ? 0L : Math.max(0L, lastPriceMinor);
    }
}
