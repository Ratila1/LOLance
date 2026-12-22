package com.idfinance.bff.market_data.dto.movers;

public record MoverDto(
        String ticker,
        double changePct,
        long lastPriceMinor,
        double hypeIndex,
        double velocity,
        String trend
) {
}
