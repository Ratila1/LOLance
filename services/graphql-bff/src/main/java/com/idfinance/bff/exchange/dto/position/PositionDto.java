package com.idfinance.bff.exchange.dto.position;

public record PositionDto(String ticker, long quantity,
                          long reservedQuantity, long avgPriceMinor) {
}