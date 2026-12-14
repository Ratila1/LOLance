package com.idfinance.bff.exchange.dto.order;

public record PlaceOrderInput(String ticker, com.idfinance.bff.core.domain.OrderSide side, com.idfinance.bff.core.domain.OrderType type, long quantity,
                              Long priceMinor, String idempotencyKey) {
}