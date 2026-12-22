package com.idfinance.bff.market_data.dto.hype;

import java.util.List;

public record HypeBatchDto(
        List<HypeDto> items
) {
}
