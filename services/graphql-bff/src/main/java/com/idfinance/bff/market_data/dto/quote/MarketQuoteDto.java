package com.idfinance.bff.market_data.dto.quote;

public record MarketQuoteDto(
        String ticker,
        long lastPriceMinor,
        double change1mPct,
        double change15mPct,
        long volume15m,
        String asOf
) {
}
