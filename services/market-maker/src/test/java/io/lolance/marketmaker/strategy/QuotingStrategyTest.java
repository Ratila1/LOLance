package io.lolance.marketmaker.strategy;

import io.lolance.marketmaker.strategy.QuotingStrategy.QuoteLevel;
import io.lolance.marketmaker.strategy.QuotingStrategy.QuotePlan;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class QuotingStrategyTest {

    private static QuotingStrategy strategy(long spread, int levels, long levelSize, double k, double h0, long threshold) {
        return new QuotingStrategy(spread, levels, levelSize, k, h0, threshold, 0.0);
    }

    private static QuotingStrategy strategy(long spread, int levels, long levelSize, double k, double h0,
                                            long threshold, double skew) {
        return new QuotingStrategy(spread, levels, levelSize, k, h0, threshold, skew);
    }

    private static QuotingStrategy calibrated() {
        return strategy(1, 3, 100, 2.0, 40000.0, 1);
    }

    @Test
    void fairPriceEqualsBaseWithoutHype() {
        QuotingStrategy strategy = strategy(1, 3, 100, 0.5, 10.0, 1);

        assertThat(strategy.fairPriceMinor(120, 0.0)).isEqualTo(120);
    }

    @Test
    void fairPriceFollowsAdrFormula() {
        QuotingStrategy strategy = strategy(1, 3, 100, 0.5, 10.0, 1);

        // 120 * (1 + 0.5 * ln(2)) = 161.59 -> 162
        assertThat(strategy.fairPriceMinor(120, 10.0)).isEqualTo(162);
        // 200 * (1 + 0.5 * ln(1 + 40/10)) = 360.94 -> 361
        assertThat(strategy.fairPriceMinor(200, 40.0)).isEqualTo(361);
    }

    @Test
    void fairPriceTreatsNegativeOrBrokenHypeAsZero() {
        QuotingStrategy strategy = strategy(1, 3, 100, 0.5, 10.0, 1);

        assertThat(strategy.fairPriceMinor(120, -5.0)).isEqualTo(120);
        assertThat(strategy.fairPriceMinor(120, Double.NaN)).isEqualTo(120);
        assertThat(strategy.fairPriceMinor(120, Double.POSITIVE_INFINITY)).isEqualTo(120);
    }

    @Test
    void fairPriceCalibratesOrdinaryDemandNearBase() {
        QuotingStrategy strategy = calibrated();

        // Median 1-minute index in the live feed (~778) with neutral momentum stays near the base.
        assertThat(strategy.fairPriceMinor(1000, 778, 1.0)).isEqualTo(1039);
        assertThat(strategy.fairPriceMinor(1000, 272, 15.0)).isLessThan(1050);
    }

    @Test
    void fairPriceViralSpikeIsCappedAtSixTimesBase() {
        QuotingStrategy strategy = calibrated();

        assertThat(strategy.fairPriceMinor(1000, 87_226, 12.15)).isEqualTo(3878);
        assertThat(strategy.fairPriceMinor(1000, 500_000, 10.0)).isEqualTo(6000);
    }

    @Test
    void fairPriceFadingHypeCanFallBelowBase() {
        QuotingStrategy strategy = calibrated();

        assertThat(strategy.fairPriceMinor(1000, 1_882, 0.08)).isEqualTo(929);
        assertThat(strategy.fairPriceMinor(1000, 100_000, 0.1))
                .isLessThan(strategy.fairPriceMinor(1000, 100_000, 3.0));
    }

    @Test
    void fairPriceMomentumIsNeutralAtVelocityOne() {
        QuotingStrategy strategy = calibrated();

        assertThat(strategy.fairPriceMinor(1000, 10_000, 1.0))
                .isEqualTo(strategy.fairPriceMinor(1000, 10_000, 1.0001));
    }

    @Test
    void planUsesMomentumForQuoting() {
        QuotingStrategy strategy = calibrated();

        assertThat(strategy.plan("FADE", 1000, 1_882, 0.08, 0, 0).fairPriceMinor()).isEqualTo(929);
        assertThat(strategy.plan("VIRAL", 1000, 87_226, 12.15, 0, 0).fairPriceMinor()).isEqualTo(3878);
    }

    @Test
    void fairPriceIsNeverBelowOneMinorUnit() {
        QuotingStrategy strategy = strategy(1, 3, 100, 0.0, 10.0, 1);

        assertThat(strategy.fairPriceMinor(1, 0.0)).isEqualTo(1);
        assertThat(strategy.fairPriceMinor(0, 0.0)).isZero();
        assertThat(strategy.fairPriceMinor(-10, 0.0)).isZero();
    }

    @Test
    void planBuildsLevelsAroundFairWithConfiguredSpreadAndSize() {
        QuotingStrategy strategy = strategy(5, 3, 100, 0.0, 10.0, 1);

        QuotePlan plan = strategy.plan("STONKS", 120, 0.0, 1000, 0);

        assertThat(plan.ticker()).isEqualTo("STONKS");
        assertThat(plan.fairPriceMinor()).isEqualTo(120);
        assertThat(plan.bids()).containsExactly(
                new QuoteLevel(115, 100),
                new QuoteLevel(110, 100),
                new QuoteLevel(105, 100));
        assertThat(plan.asks()).containsExactly(
                new QuoteLevel(125, 100),
                new QuoteLevel(130, 100),
                new QuoteLevel(135, 100));
    }

    @Test
    void fairPriceIsAnchoredToListingPriceWithoutCompoundingTrades() {
        QuotingStrategy strategy = calibrated();

        // Fixed listing anchor: ordinary hype gives 1.039x the listing price, independent of fills.
        assertThat(strategy.plan("STONKS", 1000, 778, 1.0, 0, 0).fairPriceMinor()).isEqualTo(1039L);

        QuotePlan plan = strategy.plan("STONKS", 120, 0.0, 1000, 0);
        assertThat(plan.fairPriceMinor()).isEqualTo(120);
        assertThat(plan.bids()).extracting(QuoteLevel::priceMinor).containsExactly(119L, 118L, 117L);
        assertThat(plan.asks()).extracting(QuoteLevel::priceMinor).containsExactly(121L, 122L, 123L);
    }

    @Test
    void longPositionSkewsFairDownAndShortPositionSkewsItUp() {
        QuotingStrategy strategy = strategy(1, 1, 100, 0.0, 10.0, 1, 0.2);

        assertThat(strategy.plan("STONKS", 100, 0.0, 0, 1000).fairPriceMinor()).isEqualTo(100);
        // Long the whole limit: fair drops by skew * utilization = 20 %.
        assertThat(strategy.plan("STONKS", 100, 0.0, 1000, 1000).fairPriceMinor()).isEqualTo(80);
        // Half the limit: half the skew.
        assertThat(strategy.plan("STONKS", 100, 0.0, 500, 1000).fairPriceMinor()).isEqualTo(90);
        // Short the whole limit: fair rises by the same amount.
        assertThat(strategy.plan("STONKS", 100, 0.0, -1000, 1000).fairPriceMinor()).isEqualTo(120);
    }

    @Test
    void positionAtTheCapStopsQuotingTheSideThatWouldGrowIt() {
        QuotingStrategy strategy = strategy(1, 2, 100, 0.0, 10.0, 1, 0.0);

        QuotePlan long_ = strategy.plan("STONKS", 100, 0.0, 1000, 1000);
        assertThat(long_.bids()).isEmpty();
        assertThat(long_.asks()).hasSize(2);

        QuotePlan short_ = strategy.plan("STONKS", 100, 0.0, -1000, 1000);
        assertThat(short_.bids()).hasSize(2);
        assertThat(short_.asks()).isEmpty();
    }

    @Test
    void zeroPositionLimitDisablesBothTheCapAndTheSkew() {
        QuotingStrategy strategy = strategy(1, 1, 100, 0.0, 10.0, 1, 0.2);

        QuotePlan plan = strategy.plan("STONKS", 100, 0.0, 100_000, 0);

        assertThat(plan.fairPriceMinor()).isEqualTo(100);
        assertThat(plan.bids()).hasSize(1);
        assertThat(plan.asks()).hasSize(1);
    }

    @Test
    void planSkipsLevelsThatWouldReachZero() {
        QuotingStrategy strategy = strategy(1, 3, 5, 0.0, 10.0, 1);

        QuotePlan plan = strategy.plan("TINY", 2, 0.0, 15, 0);

        assertThat(plan.fairPriceMinor()).isEqualTo(2);
        assertThat(plan.bids()).containsExactly(new QuoteLevel(1, 5));
        assertThat(plan.asks()).containsExactly(
                new QuoteLevel(3, 5),
                new QuoteLevel(4, 5),
                new QuoteLevel(5, 5));
    }

    @Test
    void planIsEmptyWithoutUsableBasePrice() {
        QuotingStrategy strategy = strategy(1, 3, 100, 0.5, 10.0, 1);

        QuotePlan plan = strategy.plan("ODD", 0, 42.0, 0, 0);

        assertThat(plan.fairPriceMinor()).isZero();
        assertThat(plan.bids()).isEmpty();
        assertThat(plan.asks()).isEmpty();
        assertThat(plan.isEmpty()).isTrue();
    }

    @Test
    void repriceOnlyWhenFairMovedAtLeastThreshold() {
        QuotingStrategy strategy = strategy(1, 3, 100, 0.5, 10.0, 5);

        assertThat(strategy.needsReprice(124, 120)).isFalse();
        assertThat(strategy.needsReprice(125, 120)).isTrue();
        assertThat(strategy.needsReprice(120, 120)).isFalse();
        assertThat(strategy.needsReprice(115, 120)).isTrue();
    }

    @Test
    void repriceUsesRelativeDeadbandAroundLastQuote() {
        QuotingStrategy strategy = new QuotingStrategy(1, 3, 100, 0.5, 10.0, 1, 0.0, 0.01);

        assertThat(strategy.needsReprice(1005, 1000)).isFalse();
        assertThat(strategy.needsReprice(1010, 1000)).isTrue();
        assertThat(strategy.needsReprice(995, 1000)).isFalse();
        assertThat(strategy.needsReprice(990, 1000)).isTrue();
    }

    @Test
    void zeroThresholdStillIgnoresUnchangedFair() {
        QuotingStrategy strategy = strategy(1, 3, 100, 0.5, 10.0, 0);

        assertThat(strategy.needsReprice(120, 120)).isFalse();
        assertThat(strategy.needsReprice(121, 120)).isTrue();
    }

    @Test
    void invalidConfigurationIsRejected() {
        assertThatThrownBy(() -> strategy(0, 1, 1, 0.5, 10.0, 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> strategy(1, 0, 1, 0.5, 10.0, 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> strategy(1, 1, 0, 0.5, 10.0, 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> strategy(1, 1, 10_001, 0.5, 10.0, 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> strategy(1, 1, 1, 0.5, 0.0, 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> strategy(1, 1, 1, -1.0, 10.0, 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> strategy(1, 1, 1, 0.5, 10.0, -1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> strategy(1, 1, 1, 0.5, 10.0, 1, 1.5))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> strategy(1, 1, 1, 0.5, 10.0, 1, -0.1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new QuotingStrategy(1, 1, 1, 0.5, 10.0, 1, 0.0, 1.0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new QuotingStrategy(1, 1, 1, 0.5, 10.0, 1, 0.0, -0.1))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void planLevelCountMatchesConfiguration() {
        QuotingStrategy strategy = strategy(2, 4, 7, 0.0, 10.0, 1);

        QuotePlan plan = strategy.plan("STONKS", 1000, 0.0, 1000, 0);

        assertThat(plan.bids()).hasSize(4);
        assertThat(plan.asks()).hasSize(4);
        assertThat(plan.totalLevels()).isEqualTo(8);
        assertThat(plan.bids()).extracting(QuoteLevel::quantity).containsOnly(7L);
    }

    @Test
    void zeroInventoryNeverQuotesAnAsk() {
        QuotingStrategy strategy = strategy(1, 3, 100, 0.0, 10.0, 1);

        QuotePlan plan = strategy.plan("STONKS", 100, 0.0, 0, 20_000);

        assertThat(plan.asks()).isEmpty();
        assertThat(plan.bids()).hasSize(3);
    }

    @Test
    void askLevelsAreCappedToSellableShares() {
        QuotingStrategy strategy = strategy(1, 3, 100, 0.0, 10.0, 1);

        QuotePlan plan = strategy.plan("STONKS", 1000, 0.0, 1.0, 1000, 150, 0);

        assertThat(plan.asks()).containsExactly(
                new QuoteLevel(1001, 100),
                new QuoteLevel(1002, 50));
        assertThat(plan.bids()).hasSize(3);
    }

    @Test
    void bidLevelsAreCappedToRemainingPositionLimit() {
        QuotingStrategy strategy = strategy(1, 3, 100, 0.0, 10.0, 1);

        QuotePlan plan = strategy.plan("STONKS", 1000, 0.0, 1.0, 9999, 0, 10_000);

        assertThat(plan.bids()).containsExactly(new QuoteLevel(999, 1));
        assertThat(plan.asks()).isEmpty();
    }

    @Test
    void bidLevelsAreCappedByCashBudgetWithoutShrinkingAsks() {
        QuotingStrategy strategy = strategy(1, 3, 100, 0.0, 10.0, 1);

        QuotePlan plan = strategy.plan("STONKS", 100, 0.0, 1.0, 1000, 1000, 20_000, 10_500);

        assertThat(plan.bids()).containsExactly(
                new QuoteLevel(99, 100),
                new QuoteLevel(98, 5));
        assertThat(plan.asks()).containsExactly(
                new QuoteLevel(101, 100),
                new QuoteLevel(102, 100),
                new QuoteLevel(103, 100));
    }

    @Test
    void zeroCashBudgetStillQuotesAsks() {
        QuotingStrategy strategy = strategy(1, 3, 100, 0.0, 10.0, 1);

        QuotePlan plan = strategy.plan("STONKS", 100, 0.0, 1.0, 1000, 1000, 20_000, 0);

        assertThat(plan.bids()).isEmpty();
        assertThat(plan.asks()).hasSize(3);
    }
}
