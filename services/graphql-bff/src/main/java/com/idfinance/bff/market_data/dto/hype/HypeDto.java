package com.idfinance.bff.market_data.dto.hype;

public record HypeDto(
        String ticker,
        String window,
        double index,
        long eventsCount,
        double ratePerMin,
        double velocity,
        String trend,
        HypeTotalsDto totals,
        String computedAt
) {
}
