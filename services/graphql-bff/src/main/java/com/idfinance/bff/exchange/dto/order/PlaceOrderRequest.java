package com.idfinance.bff.exchange.dto.order;

public record PlaceOrderRequest(String ticker, String side, String type, long quantity, Long priceMinor) {
}
