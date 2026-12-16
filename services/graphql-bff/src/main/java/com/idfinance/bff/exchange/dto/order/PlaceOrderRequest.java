package com.idfinance.bff.exchange.dto.order;

import com.idfinance.bff.core.domain.OrderSide;
import com.idfinance.bff.core.domain.OrderType;

/**
 * Bound directly to the GraphQL {@code PlaceOrderInput}; {@code idempotencyKey} is sent to
 * exchange-service as the {@code Idempotency-Key} header, and is part of the body as well
 * so the two can never disagree.
 */
public record PlaceOrderRequest(
        String ticker,
        OrderSide side,
        OrderType type,
        long quantity,
        Long priceMinor,
        String idempotencyKey
) {
}
