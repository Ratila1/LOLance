package io.lolance.marketmaker.strategy;

import io.lolance.marketmaker.config.MarketMakerProperties;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure quoting math (spec §7.10, ADR-0004 §3–4). No I/O, no time, no logging: everything it needs
 * is a parameter, so every rule below is a plain unit test.
 *
 * <pre>
 *   fair = base · (1 + k · ln(1 + hype / h0))
 * </pre>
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
    private final long repriceThresholdMinor;
    private final double skewStrength;
    private final double repriceRelativeThreshold;
    private final double maxAnchorStepRatio;

    public QuotingStrategy(long spreadMinor, int levels, long levelSize, double k, double h0,
                           long repriceThresholdMinor, double skewStrength) {
        this(spreadMinor, levels, levelSize, k, h0, repriceThresholdMinor, skewStrength, 0.0, 0.0);
    }

    public QuotingStrategy(long spreadMinor, int levels, long levelSize, double k, double h0,
                           long repriceThresholdMinor, double skewStrength,
                           double repriceRelativeThreshold) {
        this(spreadMinor, levels, levelSize, k, h0, repriceThresholdMinor, skewStrength,
                repriceRelativeThreshold, 0.0);
    }

    public QuotingStrategy(long spreadMinor, int levels, long levelSize, double k, double h0,
                           long repriceThresholdMinor, double skewStrength,
                           double repriceRelativeThreshold, double maxAnchorStepRatio) {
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
        if (!Double.isFinite(maxAnchorStepRatio)
                || maxAnchorStepRatio < 0 || maxAnchorStepRatio >= 1) {
            throw new IllegalArgumentException("maxAnchorStepRatio must be in [0, 1)");
        }
        this.spreadMinor = spreadMinor;
        this.levels = levels;
        this.levelSize = levelSize;
        this.k = k;
        this.h0 = h0;
        this.repriceThresholdMinor = repriceThresholdMinor;
        this.skewStrength = skewStrength;
        this.repriceRelativeThreshold = repriceRelativeThreshold;
        this.maxAnchorStepRatio = maxAnchorStepRatio;
    }

    public static QuotingStrategy from(MarketMakerProperties properties) {
        return new QuotingStrategy(properties.spreadMinor(), properties.levels(), properties.levelSize(),
                properties.fairK(), properties.fairH0(), properties.repriceThresholdMinor(),
                properties.skewStrength(), properties.repriceRelativeThreshold(),
                properties.maxAnchorStepRatio());
    }

    /** Fair price for a base price and a hype index; {@code hype <= 0} means "no signal". */
    public long fairPriceMinor(long basePriceMinor, double hype) {
        if (basePriceMinor <= 0) {
            return 0L;
        }
        if (hype <= 0 || !Double.isFinite(hype)) {
            return basePriceMinor;
        }
        double multiplier = 1.0 + k * Math.log(1.0 + hype / h0);
        return Math.max(1L, Math.round(basePriceMinor * multiplier));
    }

    /**
     * @param marketPriceMinor last traded price, or {@code null} when the exchange has none
     * @param position         the bot's long position in this ticker (shares)
     * @param maxPosition      cap per ticker; {@code 0} disables the cap and the skew
     */
    public QuotePlan plan(String ticker, long listingPriceMinor, Long marketPriceMinor, double hype,
                          long position, long maxPosition) {
        return plan(ticker, listingPriceMinor, marketPriceMinor, null, hype, position, maxPosition);
    }

    /**
     * @param previousAnchorMinor last quoted fair price (used to clamp anomalous single-trade jumps),
     *                            or {@code null} on initial bootstrap (falls back to {@code listingPriceMinor})
     */
    public QuotePlan plan(String ticker, long listingPriceMinor, Long marketPriceMinor,
                          Long previousAnchorMinor, double hype, long position, long maxPosition) {
        long base;
        if (marketPriceMinor != null && marketPriceMinor > 0) {
            long reference = (previousAnchorMinor != null && previousAnchorMinor > 0)
                    ? previousAnchorMinor
                    : listingPriceMinor;
            base = clampAnchor(marketPriceMinor, reference);
        } else {
            base = listingPriceMinor;
        }
        long fair = withInventorySkew(fairPriceMinor(base, hype), position, maxPosition);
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

    /**
     * Limits how far the market-price anchor can jump relative to the previous anchor in one cycle,
     * dampening wash-trade / anomalous single-trade spikes.
     */
    long clampAnchor(long candidateMinor, long referenceMinor) {
        if (referenceMinor <= 0 || maxAnchorStepRatio <= 0) {
            return candidateMinor;
        }
        long minAllowed = Math.max(1L, Math.round(referenceMinor * (1.0 - maxAnchorStepRatio)));
        long maxAllowed = Math.max(minAllowed, Math.round(referenceMinor * (1.0 + maxAnchorStepRatio)));
        return Math.clamp(candidateMinor, minAllowed, maxAllowed);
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
