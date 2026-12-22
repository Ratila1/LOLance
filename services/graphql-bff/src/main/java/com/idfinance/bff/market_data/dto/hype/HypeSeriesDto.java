package com.idfinance.bff.market_data.dto.hype;

import java.util.List;

public record HypeSeriesDto(
        String ticker,
        String step,
        List<HypePointDto> points
) {
}
