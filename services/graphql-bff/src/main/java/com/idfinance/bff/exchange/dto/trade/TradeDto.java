package com.idfinance.bff.exchange.dto.trade;

import java.util.UUID;

public record TradeDto(UUID tradeId, String ticker, long sequence, long priceMinor,
                       long quantity, UUID buyerId, UUID sellerId, String kind,
                       String executedAt) {
}