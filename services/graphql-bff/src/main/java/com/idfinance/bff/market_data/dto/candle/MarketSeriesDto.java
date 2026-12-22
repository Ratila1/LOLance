package com.idfinance.bff.market_data.dto.candle;

import java.util.List;

public record MarketSeriesDto(
        String ticker,
        String interval,
        List<CandleDto> candles,
        boolean indicative
) {
}
