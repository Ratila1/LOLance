package io.lolance.marketdata.projection;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

@Component
public class HypeCalculator {
    public record Totals(long views, long likes, long reposts) {}
    public record Hype(String ticker, String window, double index, long eventsCount, double ratePerMin,
                double velocity, String trend, Totals totals, Instant computedAt) {}
    public record Point(Instant t, double value) {}
    public record Series(String ticker, String step, List<Point> points) {}
    public record History(long minute, Totals totals, double[] weights, long[] counts) {
        static History empty(long minute) {
            return new History(minute, new Totals(0, 0, 0), new double[60], new long[60]);
        }
    }

    private final int view;
    private final int like;
    private final int repost;
    private final double halfLife;
    private final double viral;
    private final double rising;
    private final double fading;
    private final double minRate;

    HypeCalculator(@Value("${market.hype.view}") int view, @Value("${market.hype.like}") int like,
                   @Value("${market.hype.repost}") int repost,
                   @Value("${market.hype.half-life-minutes}") double halfLife,
                   @Value("${market.hype.viral}") double viral, @Value("${market.hype.rising}") double rising,
                   @Value("${market.hype.fading}") double fading, @Value("${market.hype.min-rate}") double minRate) {
        if (view < 0 || like < 0 || repost < 0 || !(halfLife > 0 && viral > rising && rising > fading
                && fading >= 0 && minRate >= 0)) {
            throw new IllegalArgumentException("Invalid hype settings");
        }
        this.view = view;
        this.like = like;
        this.repost = repost;
        this.halfLife = halfLife;
        this.viral = viral;
        this.rising = rising;
        this.fading = fading;
        this.minRate = minRate;
    }

    /** Resolves the supported window strings into minute counts. */
    public static int minutes(String window) {
        return switch (window) {
            case "1m" -> 1;
            case "5m" -> 5;
            case "15m" -> 15;
            case "1h" -> 60;
            default -> throw new IllegalArgumentException("Invalid window");
        };
    }

    /** Keeps lifetime reaction totals and stores the most recent 60 minutes for scoring. */
    Map<String, History> histories(List<JsonNode> rows, long minute) {
        Map<String, History> result = new HashMap<>();
        for (var row : rows) {
            String ticker = row.get("ticker").asString();
            var history = result.computeIfAbsent(ticker, key -> History.empty(minute));
            long views = row.get("views").asLong();
            long likes = row.get("likes").asLong();
            long reposts = row.get("reposts").asLong();
            var totals = history.totals();
            long age = minute - row.get("minute").asLong();
            if (age >= 0 && age < 60) {
                history.weights()[(int) age] = (double) views * view + (double) likes * like + (double) reposts * repost;
                history.counts()[(int) age] = views + likes + reposts;
            }
            result.put(ticker, new History(minute, new Totals(totals.views() + views,
                    totals.likes() + likes, totals.reposts() + reposts), history.weights(), history.counts()));
        }
        return Map.copyOf(result);
    }

    /**
     * Weights recent reactions more heavily and compares the current minute against the 15-minute
     * average.
     */
    public Hype calculate(String ticker, String window, History history, Instant now) {
        int length = minutes(window);
        long count = 0;
        double index = 0;
        double weighted = 0;
        double recent = 0;
        for (int age = 0; age < Math.max(length, 15); age++) {
            double weight = history.weights()[age];
            if (age < 15) {
                recent += weight;
            }
            if (age < length) {
                count += history.counts()[age];
                weighted += weight;
                index += weight * Math.pow(0.5, age / halfLife);
            }
        }
        double current = history.weights()[0];
        double velocity = velocityAt(history, 0);
        String trend = "FLAT";
        if (velocity >= viral && current >= minRate) {
            trend = "VIRAL";
        } else if (velocity >= rising) {
            trend = "RISING";
        } else if (recent > 0 && velocity <= fading) {
            trend = "FADING";
        }
        return new Hype(ticker, window, index, count, weighted / length, velocity, trend, history.totals(), now);
    }

    /**
     * Velocity at a historical minute offset (0 = current minute): the weight of that minute
     * divided by the average weight of the 15 minutes ending at it. Used by fair-price history so
     * past candles are computed with the same momentum rule as the live quote.
     */
    public double velocityAt(History history, int ageMinutes) {
        double[] weights = history.weights();
        if (ageMinutes < 0 || ageMinutes >= weights.length) {
            return 0.0;
        }
        double recent = 0.0;
        for (int age = 0; age < 15 && ageMinutes + age < weights.length; age++) {
            recent += weights[ageMinutes + age];
        }
        return recent == 0 ? 0.0 : weights[ageMinutes] / (recent / 15.0);
    }

    /** Computes the decayed hype index at a historical minute offset (0 = current minute). */
    public double indexAt(History history, String window, int ageMinutes) {
        int length = minutes(window);
        double index = 0;
        for (int offset = 0; offset < length; offset++) {
            int idx = ageMinutes + offset;
            if (idx < 0 || idx >= history.weights().length) {
                continue;
            }
            index += history.weights()[idx] * Math.pow(0.5, offset / halfLife);
        }
        return index;
    }

    /** Groups minute weights into chart points, oldest first. */
    public Series series(String ticker, History history, String window, String step) {
        int length = minutes(window);
        int width = minutes(step);
        if (width > length) {
            throw new IllegalArgumentException("Step exceeds window");
        }
        var points = new ArrayList<Point>();
        for (int i = length; i > 0; i -= width) {
            double value = 0;
            for (int age = i - width; age < i; age++) {
                value += history.weights()[age];
            }
            points.add(new Point(Instant.ofEpochSecond((history.minute() - i + 1) * 60), value));
        }
        return new Series(ticker, step, points);
    }
}
