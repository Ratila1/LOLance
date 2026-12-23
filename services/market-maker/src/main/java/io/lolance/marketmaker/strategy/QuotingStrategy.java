package io.lolance.marketmaker.strategy;

import io.lolance.marketmaker.config.MarketMakerProperties;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure quoting math (spec §7.10, ADR-0004 §3–4). No I/O, no time, no logging: everything it needs
 * is a parameter, so every rule below is a plain unit test.
 *
 * <pre>
 *   level = ln(1 + hype / h0)
 *   momentum = shape(log2(velocity)) · hype / (hype + h0 / 4)
 *   multiplier = clamp(1 + k · level + momentumWeight · momentum,
 *                      minMultiplier, maxMultiplier)
 *   fair = listingPrice · multiplier
 * </pre>
 *
 * <p>{@code hype} is the 1-minute index and {@code velocity} is the current minute divided by its
 * 15-minute average. {@code h0=40000} is calibrated to the upper tail of the live 1-minute index,
 * so ordinary demand (~1400) moves fair by a few percent while a viral spike (50k+) still produces
 * a large multiple. The momentum term subtracts a 0.75 log2 deadband, clamps velocity to
 * [0.1, 5] and is gated by absolute hype, so sparse/restarted feeds (velocity 15 on the first
 * reaction) cannot fake virality; beyond the deadband it is positive for a real rise and negative
 * while hype fades. Without the momentum term the multiplier never fell below {@code 1}.</p>
 *
 * <p>{@code base} is the fixed listing price, not the last traded price. Multiplying the last
 * trade would compound every fill by the multiplier (a steady 1.04× demand grew the price without
 * bound), and when hype returned to zero the fair price stayed at the inflated last trade instead of
 * reverting. The listing price is the invariant reference; inventory skew and the position cap
 * handle the risk of quoting away from the last trade.</p>
 *
 * <p>The long position skews the fair price down ({@code mm.skew-strength}), so the bot becomes a
 * more aggressive seller and a less aggressive buyer as it accumulates, and stops bidding entirely
 * at {@code mm.max-position-per-ticker}.</p>
 */
public final class QuotingStrategy {

    private static final double MOMENTUM_DEADBAND = 0.75;
    private static final double MOMENTUM_MIN_VELOCITY = 0.1;
    private static final double MOMENTUM_MAX_VELOCITY = 5.0;
    private static final double MOMENTUM_HYPE_SCALE = 0.25;

    private final long spreadMinor;
    private final int levels;
    private final long levelSize;
    private final double k;
    private final double h0;
    private final double momentumWeight;
    private final double minMultiplier;
    private final double maxMultiplier;
    private final long repriceThresholdMinor;
    private final double skewStrength;
    private final double repriceRelativeThreshold;

    public QuotingStrategy(long spreadMinor, int levels, long levelSize, double k, double h0,
                           long repriceThresholdMinor, double skewStrength) {
        this(spreadMinor, levels, levelSize, k, h0, repriceThresholdMinor, skewStrength, 0.0,
                0.4, 0.5, 6.0);
    }

    public QuotingStrategy(long spreadMinor, int levels, long levelSize, double k, double h0,
                           long repriceThresholdMinor, double skewStrength,
                           double repriceRelativeThreshold) {
        this(spreadMinor, levels, levelSize, k, h0, repriceThresholdMinor, skewStrength,
                repriceRelativeThreshold, 0.4, 0.5, 6.0);
    }

    public QuotingStrategy(long spreadMinor, int levels, long levelSize, double k, double h0,
                           long repriceThresholdMinor, double skewStrength,
                           double repriceRelativeThreshold,
                           double momentumWeight, double minMultiplier, double maxMultiplier) {
        if (spreadMinor < 1) {
            throw new IllegalArgumentException("spreadMinor must be >= 1");
        }
        if (levels < 1) {
            throw new IllegalArgumentException("levels must be >= 1");
        }
        if (levelSize < 1 || levelSize > 10_000) {
            throw new IllegalArgumentException("levelSize must be in [1, 10000]");
        }
        if (!Double.isFinite(k) || k < 0) {
            throw new IllegalArgumentException("k must be finite and >= 0");
        }
        if (!Double.isFinite(h0) || h0 <= 0) {
            throw new IllegalArgumentException("h0 must be finite and > 0");
        }
        if (!Double.isFinite(momentumWeight) || momentumWeight < 0) {
            throw new IllegalArgumentException("momentumWeight must be finite and >= 0");
        }
        if (!Double.isFinite(minMultiplier) || minMultiplier <= 0 || minMultiplier > 1) {
            throw new IllegalArgumentException("minMultiplier must be in (0, 1]");
        }
        if (!Double.isFinite(maxMultiplier) || maxMultiplier < 1 || maxMultiplier < minMultiplier) {
            throw new IllegalArgumentException("maxMultiplier must be >= max(1, minMultiplier)");
        }
        if (repriceThresholdMinor < 0) {
            throw new IllegalArgumentException("repriceThresholdMinor must be >= 0");
        }
        if (!Double.isFinite(skewStrength) || skewStrength < 0 || skewStrength > 1) {
            throw new IllegalArgumentException("skewStrength must be in [0, 1]");
        }
        if (!Double.isFinite(repriceRelativeThreshold)
                || repriceRelativeThreshold < 0 || repriceRelativeThreshold >= 1) {
            throw new IllegalArgumentException("repriceRelativeThreshold must be in [0, 1)");
        }
        this.spreadMinor = spreadMinor;
        this.levels = levels;
        this.levelSize = levelSize;
        this.k = k;
        this.h0 = h0;
        this.momentumWeight = momentumWeight;
        this.minMultiplier = minMultiplier;
        this.maxMultiplier = maxMultiplier;
        this.repriceThresholdMinor = repriceThresholdMinor;
        this.skewStrength = skewStrength;
        this.repriceRelativeThreshold = repriceRelativeThreshold;
    }

    public static QuotingStrategy from(MarketMakerProperties properties) {
        return new QuotingStrategy(properties.spreadMinor(), properties.levels(), properties.levelSize(),
                properties.fairK(), properties.fairH0(), properties.repriceThresholdMinor(),
                properties.skewStrength(), properties.repriceRelativeThreshold(),
                properties.fairMomentumWeight(), properties.fairMinMultiplier(),
                properties.fairMaxMultiplier());
    }

    /** Fair price for a base price and a hype index; {@code hype <= 0} means "no signal". */
    public long fairPriceMinor(long basePriceMinor, double hype) {
        return fairPriceMinor(basePriceMinor, hype, 1.0);
    }

    /**
     * Fair price for a base price, hype index and its momentum. A non-positive or non-finite hype
     * means "no signal" and returns the base price; a non-positive velocity is treated as neutral.
     */
    public long fairPriceMinor(long basePriceMinor, double hype, double velocity) {
        if (basePriceMinor <= 0) {
            return 0L;
        }
        if (hype <= 0 || !Double.isFinite(hype)) {
            return basePriceMinor;
        }
        double level = Math.log1p(hype / h0);
        double momentum = momentumFactor(hype, velocity);
        double multiplier = 1.0 + k * level + momentumWeight * momentum;
        multiplier = Math.max(minMultiplier, Math.min(maxMultiplier, multiplier));
        return Math.max(1L, Math.round(basePriceMinor * multiplier));
    }

    private double momentumFactor(double hype, double velocity) {
        if (!(velocity > 0) || !Double.isFinite(velocity)) {
            return 0.0;
        }
        double clamped = Math.max(MOMENTUM_MIN_VELOCITY, Math.min(MOMENTUM_MAX_VELOCITY, velocity));
        double logVelocity = Math.log(clamped) / Math.log(2.0);
        double excess = Math.signum(logVelocity)
                * Math.max(0.0, Math.abs(logVelocity) - MOMENTUM_DEADBAND);
        double confidence = hype / (hype + h0 * MOMENTUM_HYPE_SCALE);
        return excess * confidence;
    }

    /**
     * @param position    the bot's long position in this ticker (shares)
     * @param maxPosition cap per ticker; {@code 0} disables the cap and the skew
     */
    public QuotePlan plan(String ticker, long listingPriceMinor, double hype,
                          long position, long maxPosition) {
        return plan(ticker, listingPriceMinor, hype, 1.0, position, maxPosition);
    }

    /**
     * @param hype        current 1-minute hype index
     * @param velocity    current minute divided by its 15-minute average; 1 means neutral
     * @param position    the bot's long position in this ticker (shares)
     * @param maxPosition cap per ticker; {@code 0} disables the cap and the skew
     */
    public QuotePlan plan(String ticker, long listingPriceMinor, double hype, double velocity,
                          long position, long maxPosition) {
        return plan(ticker, listingPriceMinor, hype, velocity, position,
                Math.max(0L, position), maxPosition);
    }

    /**
     * Builds the quote plan capped by the shares that can back the ask side and by the remaining
     * position room on both sides.
     *
     * @param position        the bot's long position in this ticker (shares)
     * @param sellableShares  shares available to back asks (free plus reservations that will be
     *                        released before replacement); capped by {@code max(0, position)}
     * @param maxPosition     cap per ticker; {@code 0} disables the cap and the skew
     */
    public QuotePlan plan(String ticker, long listingPriceMinor, double hype, double velocity,
                          long position, long sellableShares, long maxPosition) {
        return plan(ticker, listingPriceMinor, hype, velocity, position, sellableShares, maxPosition,
                Long.MAX_VALUE);
    }

    /**
     * Builds the quote plan capped by sellable shares, position room and the cash available for
     * bid reservations. A bid level is only emitted when its full cost including the conservative
     * fee allowance fits the remaining budget, while asks are never reduced by a missing budget.
     *
     * @param position         the bot's long position in this ticker (shares)
     * @param sellableShares   shares available to back asks (free plus reservations that will be
     *                         released before replacement); capped by {@code max(0, position)}
     * @param maxPosition      cap per ticker; {@code 0} disables the cap and the skew
     * @param buyBudgetMinor   maximum cash to reserve for bids on this ticker
     */
    public QuotePlan plan(String ticker, long listingPriceMinor, double hype, double velocity,
                          long position, long sellableShares, long maxPosition, long buyBudgetMinor) {
        long fair = withInventorySkew(fairPriceMinor(listingPriceMinor, hype, velocity), position, maxPosition);
        if (fair <= 0) {
            return new QuotePlan(ticker, 0L, List.of(), List.of());
        }
        long fullSide = (long) levels * levelSize;
        long remainingBids = buyCapacity(position, maxPosition, fullSide);
        long remainingAsks = sellCapacity(position, sellableShares, maxPosition, fullSide);
        long remainingBudget = Math.max(0L, buyBudgetMinor);
        List<QuoteLevel> bids = new ArrayList<>(levels);
        List<QuoteLevel> asks = new ArrayList<>(levels);
        for (int i = 1; i <= levels; i++) {
            long offset = spreadMinor * i;
            if (remainingBids > 0 && remainingBudget > 0) {
                long bidPrice = fair - offset;
                if (bidPrice > 0) {
                    long unitCost = estimatedBuyCostMinor(bidPrice, 1);
                    long affordable = unitCost <= 0 ? 0 : remainingBudget / unitCost;
                    long quantity = Math.min(Math.min(levelSize, remainingBids), affordable);
                    if (quantity > 0) {
                        long cost = estimatedBuyCostMinor(bidPrice, quantity);
                        if (cost <= remainingBudget) {
                            bids.add(new QuoteLevel(bidPrice, quantity));
                            remainingBids -= quantity;
                            remainingBudget -= cost;
                        }
                    }
                }
            }
            if (remainingAsks > 0) {
                long askPrice = fair + offset;
                if (askPrice > 0) {
                    long quantity = Math.min(levelSize, remainingAsks);
                    asks.add(new QuoteLevel(askPrice, quantity));
                    remainingAsks -= quantity;
                }
            }
        }
        return new QuotePlan(ticker, fair, List.copyOf(bids), List.copyOf(asks));
    }

    /**
     * Conservative cash reservation for a BUY quantity: price plus the exchange's per-share fee
     * with 20 bps allowance (the default maker/taker fee is 10 bps, and fees are rounded up per
     * share). Used both to cap bid plans and to keep the engine's cycle cash pool conservative.
     */
    public static long estimatedBuyCostMinor(long priceMinor, long quantity) {
        if (priceMinor <= 0 || quantity <= 0) {
            return 0L;
        }
        long feePerShare = Math.max(1L, (priceMinor + 499L) / 500L);
        long unitCost = priceMinor + feePerShare;
        if (quantity > Long.MAX_VALUE / unitCost) {
            return Long.MAX_VALUE;
        }
        return quantity * unitCost;
    }

    private static long buyCapacity(long position, long maxPosition, long fullSide) {
        if (maxPosition <= 0) {
            return fullSide;
        }
        if (position >= maxPosition) {
            return 0L;
        }
        long room = maxPosition - position;
        return room <= 0 ? fullSide : Math.min(fullSide, room);
    }

    private static long sellCapacity(long position, long sellableShares, long maxPosition, long fullSide) {
        if (position <= 0 || sellableShares <= 0) {
            return 0L;
        }
        long shares = Math.min(fullSide, Math.min(position, sellableShares));
        if (maxPosition <= 0) {
            return shares;
        }
        long room = position > Long.MAX_VALUE - maxPosition
                ? Long.MAX_VALUE
                : maxPosition + position;
        return Math.min(shares, room);
    }

    private long withInventorySkew(long fair, long position, long maxPosition) {
        if (maxPosition <= 0 || skewStrength == 0 || position == 0) {
            return fair;
        }
        double utilization = Math.clamp(position / (double) maxPosition, -1.0, 1.0);
        long skew = Math.round(fair * skewStrength * utilization);
        return Math.max(1L, fair - skew);
    }

    /**
     * Reprice only when the fair price moved beyond the absolute threshold or the relative deadband.
     * The relative deadband is measured from the last quoted price and is symmetric, so it also acts
     * as a small hysteresis band: noise or a single small reaction inside it does not cancel/replace.
     */
    public boolean needsReprice(long newFairPriceMinor, long quotedFairPriceMinor) {
        long delta = Math.abs(newFairPriceMinor - quotedFairPriceMinor);
        if (delta == 0) {
            return false;
        }
        long threshold = repriceThresholdMinor;
        if (repriceRelativeThreshold > 0) {
            long relativeThreshold = Math.round(
                Math.max(newFairPriceMinor, quotedFairPriceMinor) * repriceRelativeThreshold);
            threshold = Math.max(threshold, relativeThreshold);
        }
        return delta >= threshold;
    }

    public long spreadMinor() {
        return spreadMinor;
    }

    public int levels() {
        return levels;
    }

    public long levelSize() {
        return levelSize;
    }

    public long repriceThresholdMinor() {
        return repriceThresholdMinor;
    }

    public double repriceRelativeThreshold() {
        return repriceRelativeThreshold;
    }

    public double skewStrength() {
        return skewStrength;
    }

    public record QuoteLevel(long priceMinor, long quantity) {
    }

    public record QuotePlan(String ticker, long fairPriceMinor, List<QuoteLevel> bids, List<QuoteLevel> asks) {

        public int totalLevels() {
            return bids.size() + asks.size();
        }

        public boolean isEmpty() {
            return totalLevels() == 0;
        }
    }
}
