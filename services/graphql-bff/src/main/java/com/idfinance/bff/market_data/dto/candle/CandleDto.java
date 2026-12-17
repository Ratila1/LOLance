package com.idfinance.bff.market_data.dto.candle;

public record CandleDto(
        String ticker,
        String interval,
        String openTime,
        long open,
        long high,
        long low,
        long close,
        long volume,
        long trades
) {
}
