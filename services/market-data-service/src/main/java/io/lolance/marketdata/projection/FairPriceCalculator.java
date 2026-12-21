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

    private final double k;
    private final double h0;
    private final double momentumWeight;
    private final double minMultiplier;
    private final double maxMultiplier;
    private final String hypeWindow;

    public FairPriceCalculator(@Value("${market.pricing.fair-k:2.0}") double k,
                               @Value("${market.pricing.fair-h0:8000}") double h0,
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
     * <p>The level term is {@code k * ln(1 + hype / h0)}; h0 is calibrated to the 1-minute index of
     * ordinary demand (see calibration note), so normal engagement stays near the base price and
     * only a viral spike produces a large multiple. The momentum term is the log2 of the current
     * minute divided by its 15-minute average: positive for a rising/viral ticker, negative while
     * the same hype fades. Both terms are clamped to [minMultiplier, maxMultiplier].</p>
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
        double safeVelocity = (velocity > 0 && Double.isFinite(velocity)) ? velocity : 1.0;
        double level = Math.log1p(hype / h0);
        double momentum = Math.log(safeVelocity) / Math.log(2.0);
        double raw = 1.0 + k * level + momentumWeight * momentum;
        return Math.max(minMultiplier, Math.min(maxMultiplier, raw));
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
        double currentVelocity = calculator.calculate(ticker, hypeWindow, history, Instant.ofEpochSecond(currentMinute * 60L)).velocity();
        long listedMinute = listedAtMs > 0 ? Math.floorDiv(listedAtMs, 60_000L) : currentMinute - 59;
        long firstMinute = Math.max(currentMinute - 59, Math.min(currentMinute, listedMinute));

        // Seed opening price from the minute before the visible range (pre-listing => 0 hype),
        // or from the first visible minute when the asset is older than the 60-minute hype window.
        int seedAge = (int) (currentMinute - firstMinute + 1);
        long prevClose = seedAge < history.weights().length
                ? fairPriceMinor(basePriceMinor, calculator.indexAt(history, hypeWindow, seedAge), 1.0)
                : fairPriceMinor(basePriceMinor, calculator.indexAt(history, hypeWindow, (int) (currentMinute - firstMinute)), 1.0);

        List<Candle> buckets = new ArrayList<>();
        long activeBucket = Long.MIN_VALUE;
        long open = prevClose;
        long high = prevClose;
        long low = prevClose;
        long close = prevClose;

        for (long minute = firstMinute; minute <= currentMinute; minute++) {
            int age = (int) (currentMinute - minute);
            long fair = fairPriceMinor(basePriceMinor, calculator.indexAt(history, hypeWindow, age),
                    age == 0 ? currentVelocity : 1.0);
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
