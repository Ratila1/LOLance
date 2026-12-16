package com.idfinance.bff.exchange.dto.order;

import com.idfinance.bff.exchange.dto.level.LevelDto;

import java.util.List;

public record OrderBookDto(String ticker, Long lastPriceMinor,
                           List<LevelDto> bids, List<LevelDto> asks, String asOf) {
}
