package io.lolance.exchange.domain.model;

import java.util.UUID;

/**
 * Cumulative cost basis is stored ({@code costMinor}); average price is derived
 * at read time so truncation never feeds back into subsequent accounting.
 */
public record Position(
        UUID playerId,
        String ticker,
        long quantity,
        long reservedQuantity,
        long costMinor
) {
    public long avgPriceMinor() {
        return quantity == 0 ? 0L : costMinor / quantity;
    }

    public long availableQuantity() {
        return quantity - reservedQuantity;
    }

    public Position withCostMinor(long newCostMinor) {
        return new Position(playerId, ticker, quantity, reservedQuantity, newCostMinor);
    }

    public Position withReservedQuantity(long newReservedQuantity) {
        return new Position(playerId, ticker, quantity, newReservedQuantity, costMinor);
    }

    /** Buyer-side accumulation: qty grows, cost grows by qty*price exactly. */
    public Position acquired(long qty, long priceMinor) {
        return new Position(playerId, ticker,
                Math.addExact(quantity, qty),
                reservedQuantity,
                Math.addExact(costMinor, Math.multiplyExact(qty, priceMinor)));
    }

    /**
     * Cost basis remaining after selling {@code qty}: proportional reduction
     * (floor), full exit zeroes any truncation residue.
     */
    public long costAfterSelling(long qty) {
        if (qty <= 0 || quantity == 0) {
            return costMinor;
        }
        if (qty >= quantity) {
            return 0L;
        }
        return costMinor - Math.multiplyExact(costMinor, qty) / quantity;
    }
}
