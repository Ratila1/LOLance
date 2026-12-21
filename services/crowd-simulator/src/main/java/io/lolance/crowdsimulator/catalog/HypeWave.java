package io.lolance.crowdsimulator.catalog;

import java.time.Duration;
import java.time.Instant;

public record HypeWave(MemeRegistry.HypeTier tier, int peakViewsPerSecond, Instant startsAt,
                       int riseSeconds, int peakSeconds, int fadeSeconds) {
    public enum Phase {
        RISING, PEAK, FADING
    }

    /** Returns the current phase, or null once the wave ends. */
    public Phase phase(Instant now) {
        double seconds = elapsedSeconds(now);
        if (seconds < riseSeconds) {
            return Phase.RISING;
        }
        if (seconds < riseSeconds + peakSeconds) {
            return Phase.PEAK;
        }
        return seconds < riseSeconds + peakSeconds + fadeSeconds ? Phase.FADING : null;
    }

    /** Moves from the baseline to the chosen tier's peak and smoothly back to the baseline. */
    public double viewsPerSecond(int baseline, Instant now) {
        Phase current = phase(now);
        if (current == null) {
            return baseline;
        }
        double seconds = elapsedSeconds(now);
        double intensity = switch (current) {
            case RISING -> smooth(seconds / riseSeconds);
            case PEAK -> 1;
            case FADING -> 1 - smooth((seconds - riseSeconds - peakSeconds) / fadeSeconds);
        };
        return baseline + (peakViewsPerSecond - baseline) * intensity;
    }

    private double elapsedSeconds(Instant now) {
        return Duration.between(startsAt, now).toMillis() / 1000.0;
    }

    private static double smooth(double progress) {
        double bounded = Math.clamp(progress, 0, 1);
        return bounded * bounded * (3 - 2 * bounded);
    }
}
