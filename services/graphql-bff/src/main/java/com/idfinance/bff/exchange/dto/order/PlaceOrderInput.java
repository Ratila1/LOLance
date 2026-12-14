package com.idfinance.bff.exchange.dto.order;

import com.idfinance.bff.core.domain.SideArg;
import com.idfinance.bff.core.domain.TypeArg;

public record PlaceOrderInput(String ticker, SideArg side, TypeArg type, long quantity,
                              Long priceMinor, String idempotencyKey) {
}