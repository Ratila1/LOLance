package com.idfinance.bff.market_data.dto.movers;

import java.util.List;

public record MoversDto(
        String window,
        List<MoverDto> items
) {
}
