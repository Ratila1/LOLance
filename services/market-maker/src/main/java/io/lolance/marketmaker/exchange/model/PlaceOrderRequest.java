package io.lolance.marketmaker.exchange.model;

/**
 * Request body for {@code POST /api/orders} per contracts/openapi/exchange.yaml.
 * {@code priceMinor} is required for LIMIT and must be null for MARKET.
 */
public record PlaceOrderRequest(
        String ticker,
        Side side,
        OrderType type,
        long quantity,
        Long priceMinor
) {

    public static PlaceOrderRequest limit(String ticker, Side side, long quantity, long priceMinor) {
        return new PlaceOrderRequest(ticker, side, OrderType.LIMIT, quantity, priceMinor);
    }
}
