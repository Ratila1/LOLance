package com.idfinance.bff.exchange.dto.order;

import com.idfinance.bff.core.domain.OrderSide;
import com.idfinance.bff.core.domain.OrderType;

public record PlaceOrderRequest(
        String ticker,
        OrderSide side,
        OrderType type,
        long quantity,
        Long priceMinor,
        String idempotencyKey
) {
}
