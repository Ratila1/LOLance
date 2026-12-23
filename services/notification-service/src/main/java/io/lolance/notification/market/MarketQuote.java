package io.lolance.notification.market;

public record MarketQuote(
        String ticker,
        long fairPriceMinor,
        long lastPriceMinor,
        boolean hasTrades
) {}
