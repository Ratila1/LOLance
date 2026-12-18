package com.idfinance.bff.exchange.dto.order;

import java.util.UUID;

public record OrderDto(UUID orderId, String ticker, String side, String type,
                       long quantity, Long priceMinor, long filledQuantity, Long avgFillPriceMinor,
                       String status, String statusReason, String createdAt, String updatedAt) {
}