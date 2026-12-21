package io.lolance.marketmaker.strategy;

import io.lolance.marketmaker.config.MarketMakerProperties;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure quoting math (spec §7.10, ADR-0004 §3–4). No I/O, no time, no logging: everything it needs
 * is a parameter, so every rule below is a plain unit test.
 *
 * <pre>
 *   multiplier = clamp(1 + k · ln(1 + hype / h0) + momentumWeight · log2(velocity),
 *                      minMultiplier, maxMultiplier)
 *   fair = base · multiplier
 * </pre>
 *
 * <p>{@code hype} is the 1-minute index and {@code velocity} is the current minute divided by its
 * 15-minute average. The level term is calibrated so ordinary demand produces a small change
 * ({@code h0} is the normal-demand scale); the momentum term is positive for a rising/viral ticker
 * and negative while the same hype fades. Without momentum the multiplier would never fall below
 * {@code 1}, which is why the old formula made prices rise almost indefinitely.</p>
 *
 * <p>{@code base} is the market price (last trade) when the exchange reports one, and the listing
 * price only as a fallback. Anchoring to the listing price alone makes the bot bid 119 on an
 * instrument the market trades at 60: every seller lifts those bids, and the inventory is bought at
 * twice the market value. The listing price is a reference point, not a price discovery signal.</p>
 *
 * <p>The long position skews the fair price down ({@code mm.skew-strength}), so the bot becomes a
 * more aggressive seller and a less aggressive buyer as it accumulates, and stops bidding entirely
 * at {@code mm.max-position-per-ticker}.</p>
 */
public final class QuotingStrategy {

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
        if (levelSize < 1) {
            throw new IllegalArgumentException("levelSize must be >= 1");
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
        double safeVelocity = (velocity > 0 && Double.isFinite(velocity)) ? velocity : 1.0;
        double level = Math.log1p(hype / h0);
        double momentum = Math.log(safeVelocity) / Math.log(2.0);
        double multiplier = 1.0 + k * level + momentumWeight * momentum;
        multiplier = Math.max(minMultiplier, Math.min(maxMultiplier, multiplier));
        return Math.max(1L, Math.round(basePriceMinor * multiplier));
    }

    /**
     * @param marketPriceMinor last traded price, or {@code null} when the exchange has none
     * @param position         the bot's long position in this ticker (shares)
     * @param maxPosition      cap per ticker; {@code 0} disables the cap and the skew
     */
    public QuotePlan plan(String ticker, long listingPriceMinor, Long marketPriceMinor, double hype,
                          long position, long maxPosition) {
        return plan(ticker, listingPriceMinor, marketPriceMinor, hype, 1.0, position, maxPosition);
    }

    /**
     * @param hype          current 1-minute hype index
     * @param velocity      current minute divided by its 15-minute average; 1 means neutral
     * @param position      the bot's long position in this ticker (shares)
     * @param maxPosition   cap per ticker; {@code 0} disables the cap and the skew
     */
    public QuotePlan plan(String ticker, long listingPriceMinor, Long marketPriceMinor, double hype,
                          double velocity, long position, long maxPosition) {
        long base = marketPriceMinor != null && marketPriceMinor > 0 ? marketPriceMinor : listingPriceMinor;
        long fair = withInventorySkew(fairPriceMinor(base, hype, velocity), position, maxPosition);
        if (fair <= 0) {
            return new QuotePlan(ticker, 0L, List.of(), List.of());
        }
        boolean bidsAllowed = maxPosition <= 0 || position < maxPosition;
        boolean asksAllowed = maxPosition <= 0 || position > -maxPosition;
        List<QuoteLevel> bids = new ArrayList<>(levels);
        List<QuoteLevel> asks = new ArrayList<>(levels);
        for (int i = 1; i <= levels; i++) {
            long offset = spreadMinor * i;
            if (bidsAllowed) {
                long bidPrice = fair - offset;
                if (bidPrice > 0) {
                    bids.add(new QuoteLevel(bidPrice, levelSize));
                }
            }
            if (asksAllowed) {
                long askPrice = fair + offset;
                if (askPrice > 0) {
                    asks.add(new QuoteLevel(askPrice, levelSize));
                }
            }
        }
        return new QuotePlan(ticker, fair, List.copyOf(bids), List.copyOf(asks));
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
