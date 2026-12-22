package com.idfinance.bff.exchange.dto.order;

public record TickerLive(String ticker, int depth, int tradeSize) {
}
