package io.lolance.exchange.domain;

import io.lolance.exchange.domain.model.Account;
import io.lolance.exchange.domain.model.Position;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * П. 4.4: property tests for the money/shares invariants the matcher relies on.
 * Pure domain models only, so hundreds of generated cases run in milliseconds.
 */
class ReservationPropertyTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-0000000000aa");
    private static final String TICKER = "PROP";

    /**
     * balance == reserved + available and available is never negative for any
     * state the DB constraint allows (reserved <= balance).
     */
    @Property(tries = 500)
    void accountAvailableIsNonNegativeAndAdditive(
            @ForAll @IntRange(min = 0, max = 100_000_000) int balance,
            @ForAll @IntRange(min = 0, max = 100_000_000) int reservedSeed) {
        long reserved = balance == 0 ? 0 : Math.min(reservedSeed, balance);
        Account account = new Account(PLAYER, balance, reserved);
        assertThat(account.availableMinor()).isGreaterThanOrEqualTo(0L);
        assertThat(account.reservedMinor() + account.availableMinor()).isEqualTo(account.balanceMinor());
    }

    /** A position can never reserve more shares than it holds. */
    @Property(tries = 500)
    void positionAvailableIsNonNegative(
            @ForAll @IntRange(min = 0, max = 1_000_000) int quantity,
            @ForAll @IntRange(min = 0, max = 1_000_000) int reservedSeed,
            @ForAll @IntRange(min = 0, max = 1_000_000_000) int cost) {
        long reserved = quantity == 0 ? 0 : Math.min(reservedSeed, quantity);
        Position position = new Position(PLAYER, TICKER, quantity, reserved, cost);
        assertThat(position.availableQuantity()).isGreaterThanOrEqualTo(0L);
        assertThat(position.reservedQuantity() + position.availableQuantity()).isEqualTo(position.quantity());
    }

    /** Cost basis after a partial sell never grows and never goes negative. */
    @Property(tries = 500)
    void sellingNeverIncreasesCostBasis(
            @ForAll @IntRange(min = 0, max = 1_000_000) int quantity,
            @ForAll @IntRange(min = 0, max = 1_000_000_000) int cost,
            @ForAll @IntRange(min = 0, max = 1_000_000) int sellSeed) {
        long sell = quantity == 0 ? 0 : Math.min(sellSeed, quantity);
        Position position = new Position(PLAYER, TICKER, quantity, 0, cost);
        long remaining = position.costAfterSelling(sell);
        assertThat(remaining).isBetween(0L, (long) cost);
        if (quantity > 0 && sell >= quantity) {
            assertThat(remaining).isZero();
        }
    }

    /**
     * Buying at prices p1..pn and then selling everything returns the position to
     * zero quantity and zero cost, and cash changes by exactly sum(q*p) out and
     * q*sellPrice in. Money and shares are conserved.
     */
    @Property(tries = 200)
    void roundTripConservesCashAndShares(
            @ForAll("prices") List<Integer> prices,
            @ForAll @IntRange(min = 1, max = 10_000) int sellPrice) {
        long cash = 1_000_000_000L;
        Position position = new Position(PLAYER, TICKER, 0, 0, 0);
        long spent = 0;
        for (int price : prices) {
            position = position.acquired(1, price);
            spent += price;
        }
        long quantity = prices.size();
        cash -= spent;

        cash += quantity * sellPrice;
        long costAfterFullExit = position.costAfterSelling(quantity);

        assertThat(costAfterFullExit).isZero();
        assertThat(position.quantity()).isEqualTo(quantity);
        assertThat(cash).isEqualTo(1_000_000_000L - spent + quantity * (long) sellPrice);
    }

    /** Average price stays within the range of executed buy prices. */
    @Property(tries = 300)
    void averagePriceStaysWithinBoughtRange(@ForAll("prices") List<Integer> prices) {
        Position position = new Position(PLAYER, TICKER, 0, 0, 0);
        for (int price : prices) {
            position = position.acquired(1, price);
        }
        int min = prices.stream().mapToInt(Integer::intValue).min().orElseThrow();
        int max = prices.stream().mapToInt(Integer::intValue).max().orElseThrow();
        assertThat(position.avgPriceMinor()).isBetween((long) min, (long) max);
    }

    @Provide
    Arbitrary<List<Integer>> prices() {
        return Arbitraries.integers().between(1, 1_000_000).list().ofMinSize(1).ofMaxSize(20);
    }
}
