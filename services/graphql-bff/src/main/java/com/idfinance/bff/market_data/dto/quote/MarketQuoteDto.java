package com.idfinance.bff.market_data.dto.quote;

public record MarketQuoteDto(
        String ticker,
        long lastPriceMinor,
        double change1mPct,
        double change15mPct,
        long volume15m,
        String asOf,
        Double change24hPct,
        Long fairPriceMinor,
        Double fairChange1mPct,
        Double fairChange15mPct,
        Double fairChange24hPct,
        Boolean hasTrades,
        Long initialPriceMinor
) {
    public MarketQuoteDto(
            String ticker,
            long lastPriceMinor,
            double change1mPct,
            double change15mPct,
            long volume15m,
            String asOf
    ) {
        this(ticker, lastPriceMinor, change1mPct, change15mPct, volume15m, asOf,
                null, null, null, null, null, null, null);
    }
}
