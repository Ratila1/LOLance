package io.lolance.marketdata.projection;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Mirrors market-maker's fair-price formula so public indicative quotes and pre-trade price
 * history reflect live hype and resting MM levels without fabricating executed trades.
 */
@Component
public class FairPriceCalculator {
    public record Candle(String ticker, String interval, String openTime,
                         long open, long high, long low, long close,
                         long volume, long trades) {}

    /**
     * log2-velocity band [1/2^d, 2^d] treated as neutral noise; only faster rises or sharper fades
     * move the fair price. This and the velocity clamp keep sparse/restarted feeds (velocity 15 on
     * the first reaction after silence) from looking viral.
     */
    private static final double MOMENTUM_DEADBAND = 0.75;
    private static final double MOMENTUM_MIN_VELOCITY = 0.1;
    private static final double MOMENTUM_MAX_VELOCITY = 5.0;
    /** Momentum is weighted by hype/(hype + h0/4), so tiny absolute hype cannot drive price. */
    private static final double MOMENTUM_HYPE_SCALE = 0.25;

    private final double k;
    private final double h0;
    private final double momentumWeight;
    private final double minMultiplier;
    private final double maxMultiplier;
    private final String hypeWindow;

    public FairPriceCalculator(@Value("${market.pricing.fair-k:2.0}") double k,
                               @Value("${market.pricing.fair-h0:40000}") double h0,
                               @Value("${market.pricing.fair-momentum-weight:0.4}") double momentumWeight,
                               @Value("${market.pricing.fair-min-multiplier:0.5}") double minMultiplier,
                               @Value("${market.pricing.fair-max-multiplier:6.0}") double maxMultiplier,
                               @Value("${market.pricing.hype-window:1m}") String hypeWindow) {
        if (!Double.isFinite(k) || k < 0) {
            throw new IllegalArgumentException("fair-k must be finite and >= 0");
        }
        if (!Double.isFinite(h0) || h0 <= 0) {
            throw new IllegalArgumentException("fair-h0 must be finite and > 0");
        }
        if (!Double.isFinite(momentumWeight) || momentumWeight < 0) {
            throw new IllegalArgumentException("fair-momentum-weight must be finite and >= 0");
        }
        if (!Double.isFinite(minMultiplier) || minMultiplier <= 0 || minMultiplier > 1) {
            throw new IllegalArgumentException("fair-min-multiplier must be in (0, 1]");
        }
        if (!Double.isFinite(maxMultiplier) || maxMultiplier < 1 || maxMultiplier < minMultiplier) {
            throw new IllegalArgumentException("fair-max-multiplier must be >= max(minMultiplier, 1)");
        }
        HypeCalculator.minutes(hypeWindow);
        this.k = k;
        this.h0 = h0;
        this.momentumWeight = momentumWeight;
        this.minMultiplier = minMultiplier;
        this.maxMultiplier = maxMultiplier;
        this.hypeWindow = hypeWindow;
    }

    public String hypeWindow() {
        return hypeWindow;
    }

    /** Computes the hype-adjusted fair price around basePriceMinor. */
    public long fairPriceMinor(long basePriceMinor, double hype) {
        return fairPriceMinor(basePriceMinor, hype, 1.0);
    }

    /**
     * Computes the fair price from the current hype index and its momentum.
     *
     * <p>The level term is {@code k * ln(1 + hype / h0)}; h0=40000 is the upper tail of the live
     * 1-minute index (p95 of ~31k, viral spikes 50k-190k), so ordinary demand (~1400 median) stays
     * within a few percent of the base and only a viral spike produces a large multiple. The
     * momentum term shapes log2(velocity) with a deadband, a velocity clamp and a confidence gate
     * {@code hype/(hype + h0/4)}: positive for a real viral rise, negative while hype fades, and
     * near zero for noisy low-volume minutes. Both terms are clamped to
     * [minMultiplier, maxMultiplier].</p>
     */
    public long fairPriceMinor(long basePriceMinor, double hype, double velocity) {
        if (basePriceMinor <= 0) {
            return 0L;
        }
        double multiplier = multiplier(hype, velocity);
        return Math.max(1L, Math.round(basePriceMinor * multiplier));
    }

    private double multiplier(double hype, double velocity) {
        if (hype <= 0 || !Double.isFinite(hype)) {
            return 1.0;
        }
        double level = Math.log1p(hype / h0);
        double momentum = momentumFactor(hype, velocity);
        double raw = 1.0 + k * level + momentumWeight * momentum;
        return Math.max(minMultiplier, Math.min(maxMultiplier, raw));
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

    public static double changePct(long current, long reference) {
        return reference <= 0 ? 0.0 : (current - reference) * 100.0 / reference;
    }

    /**
     * Builds OHLC candles from the ticker's 60-minute reaction history using the fair-price model.
     * Volume and trade counts are always zero because these bars represent indicative MM quotes.
     */
    public List<Candle> series(String ticker, long basePriceMinor, long listedAtMs,
                               HypeCalculator.History history, HypeCalculator calculator,
                               String interval, int limit) {
        int stepMinutes = HypeCalculator.minutes(interval);
        if (limit < 1 || limit > 1000) {
            throw new IllegalArgumentException("Invalid series limit");
        }
        if (basePriceMinor <= 0) {
            return List.of();
        }
        long stepMs = stepMinutes * 60_000L;
        long currentMinute = history.minute();
        long listedMinute = listedAtMs > 0 ? Math.floorDiv(listedAtMs, 60_000L) : currentMinute - 59;
        long firstMinute = Math.max(currentMinute - 59, Math.min(currentMinute, listedMinute));

        // Seed opening price from the minute before the visible range (pre-listing => 0 hype).
        int seedAge = (int) (currentMinute - firstMinute + 1);
        long prevClose = fairPriceMinor(basePriceMinor, calculator.indexAt(history, hypeWindow, seedAge),
                calculator.velocityAt(history, seedAge));

        List<Candle> buckets = new ArrayList<>();
        long activeBucket = Long.MIN_VALUE;
        long open = prevClose;
        long high = prevClose;
        long low = prevClose;
        long close = prevClose;

        for (long minute = firstMinute; minute <= currentMinute; minute++) {
            int age = (int) (currentMinute - minute);
            long fair = fairPriceMinor(basePriceMinor, calculator.indexAt(history, hypeWindow, age),
                    calculator.velocityAt(history, age));
            long bucketMs = Math.floorDiv(minute * 60_000L, stepMs) * stepMs;
            if (bucketMs != activeBucket) {
                if (activeBucket != Long.MIN_VALUE) {
                    buckets.add(new Candle(ticker, interval, Instant.ofEpochMilli(activeBucket).toString(),
                            open, high, low, close, 0L, 0L));
                    prevClose = close;
                }
                activeBucket = bucketMs;
                open = prevClose;
                high = Math.max(open, fair);
                low = Math.min(open, fair);
                close = fair;
            } else {
                high = Math.max(high, fair);
                low = Math.min(low, fair);
                close = fair;
            }
        }
        if (activeBucket != Long.MIN_VALUE) {
            buckets.add(new Candle(ticker, interval, Instant.ofEpochMilli(activeBucket).toString(),
                    open, high, low, close, 0L, 0L));
        }

        if (buckets.size() <= limit) {
            return List.copyOf(buckets);
        }
        return List.copyOf(buckets.subList(buckets.size() - limit, buckets.size()));
    }
}
