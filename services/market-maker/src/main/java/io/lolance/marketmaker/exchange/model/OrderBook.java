package io.lolance.marketmaker.exchange.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

/** Order book snapshot from {@code GET /api/orderbook/{ticker}} (aggregated by price). */
@JsonIgnoreProperties(ignoreUnknown = true)
public record OrderBook(
        String ticker,
        Long lastPriceMinor,
        List<Level> bids,
        List<Level> asks,
        String asOf
) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Level(Long priceMinor, Long quantity) {
    }

    public Long lastPriceOrNull() {
        return lastPriceMinor;
    }
}
