package io.lolance.marketmaker.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.net.URI;
import java.util.Objects;
import java.util.Set;

/**
 * Market-maker settings, bound from {@code mm.*} (application.yml) which maps the {@code MM_*}
 * environment variables documented in README.md.
 *
 * <p>Every knob the engine reads is a component of this record, so {@code /actuator/configprops}
 * shows the effective configuration and a typo in the environment fails binding instead of being
 * silently ignored.</p>
 */
@ConfigurationProperties(prefix = "mm")
public record MarketMakerProperties(
        String exchangeUrl,
        String marketDataUrl,
        String apiKey,
        long refreshMs,
        long initialDelayMs,
        long spreadMinor,
        int levels,
        long levelSize,
        double fairK,
        double fairH0,
        double fairMomentumWeight,
        double fairMinMultiplier,
        double fairMaxMultiplier,
        long repriceThresholdMinor,
        double skewStrength,
        long maxPositionPerTicker,
        String hypeWindow,
        long hypeMaxAgeSeconds,
        long cycleBudgetMs,
        long connectTimeoutMs,
        long requestTimeoutMs,
        long maxBackoffSeconds,
        int maxRequestsPerSecond,
        long failureBackoffMaxSeconds,
        double repriceRelativeThreshold,
        int circuitBreakerFailureThreshold,
        long circuitBreakerWindowMs,
        long circuitBreakerCooldownMs
) {

    public MarketMakerProperties {
        Objects.requireNonNull(exchangeUrl, "mm.exchange-url must be set");
        Objects.requireNonNull(marketDataUrl, "mm.market-data-url must be set");
        requireHttpUrl("mm.exchange-url", exchangeUrl);
        requireHttpUrl("mm.market-data-url", marketDataUrl);
        apiKey = apiKey == null ? "" : apiKey;
        hypeWindow = (hypeWindow == null || hypeWindow.isBlank()) ? "1m" : hypeWindow;
        if (!Set.of("1m", "5m", "15m", "1h").contains(hypeWindow)) {
            throw new IllegalArgumentException(
                    "mm.hype-window must be one of [1m, 5m, 15m, 1h], got " + hypeWindow);
        }
        if (refreshMs < 100) {
            throw new IllegalArgumentException("mm.refresh-ms must be >= 100, got " + refreshMs);
        }
        if (initialDelayMs < 0) {
            throw new IllegalArgumentException("mm.initial-delay-ms must be >= 0, got " + initialDelayMs);
        }
        if (spreadMinor < 1) {
            throw new IllegalArgumentException("mm.spread-minor must be >= 1, got " + spreadMinor);
        }
        if (levels < 1 || levels > 50) {
            throw new IllegalArgumentException("mm.levels must be in [1, 50], got " + levels);
        }
        if (levelSize < 1 || levelSize > 10_000) {
            throw new IllegalArgumentException("mm.level-size must be in [1, 10000], got " + levelSize);
        }
        if (!Double.isFinite(fairK) || fairK < 0) {
            throw new IllegalArgumentException("mm.fair-k must be finite and >= 0, got " + fairK);
        }
        if (!Double.isFinite(fairH0) || fairH0 <= 0) {
            throw new IllegalArgumentException("mm.fair-h0 must be finite and > 0, got " + fairH0);
        }
        // h0 is calibrated live to 40000 (see README); keep any positive value configurable.
        if (!Double.isFinite(fairMomentumWeight) || fairMomentumWeight < 0) {
            throw new IllegalArgumentException("mm.fair-momentum-weight must be finite and >= 0, got " + fairMomentumWeight);
        }
        if (!Double.isFinite(fairMinMultiplier) || fairMinMultiplier <= 0 || fairMinMultiplier > 1) {
            throw new IllegalArgumentException("mm.fair-min-multiplier must be in (0, 1], got " + fairMinMultiplier);
        }
        if (!Double.isFinite(fairMaxMultiplier) || fairMaxMultiplier < 1 || fairMaxMultiplier < fairMinMultiplier) {
            throw new IllegalArgumentException("mm.fair-max-multiplier must be >= max(1, mm.fair-min-multiplier), got " + fairMaxMultiplier);
        }
        if (repriceThresholdMinor < 0) {
            throw new IllegalArgumentException(
                    "mm.reprice-threshold-minor must be >= 0, got " + repriceThresholdMinor);
        }
        if (!Double.isFinite(repriceRelativeThreshold) || repriceRelativeThreshold < 0 || repriceRelativeThreshold >= 1) {
            throw new IllegalArgumentException(
                    "mm.reprice-relative-threshold must be in [0, 1), got " + repriceRelativeThreshold);
        }
        if (!Double.isFinite(skewStrength) || skewStrength < 0 || skewStrength > 1) {
            throw new IllegalArgumentException("mm.skew-strength must be in [0, 1], got " + skewStrength);
        }
        if (maxPositionPerTicker < 0) {
            throw new IllegalArgumentException(
                    "mm.max-position-per-ticker must be >= 0 (0 = unlimited), got " + maxPositionPerTicker);
        }
        if (hypeMaxAgeSeconds < 1) {
            throw new IllegalArgumentException("mm.hype-max-age-seconds must be >= 1, got " + hypeMaxAgeSeconds);
        }
        if (cycleBudgetMs < 100) {
            throw new IllegalArgumentException("mm.cycle-budget-ms must be >= 100, got " + cycleBudgetMs);
        }
        if (connectTimeoutMs < 1 || requestTimeoutMs < 1) {
            throw new IllegalArgumentException("mm.*-timeout-ms must be >= 1");
        }
        if (maxBackoffSeconds < 1) {
            throw new IllegalArgumentException("mm.max-backoff-seconds must be >= 1, got " + maxBackoffSeconds);
        }
        if (maxRequestsPerSecond < 1 || maxRequestsPerSecond > 1000) {
            throw new IllegalArgumentException(
                    "mm.max-requests-per-second must be in [1, 1000], got " + maxRequestsPerSecond);
        }
        if (failureBackoffMaxSeconds < 1) {
            throw new IllegalArgumentException(
                    "mm.failure-backoff-max-seconds must be >= 1, got " + failureBackoffMaxSeconds);
        }
        if (circuitBreakerFailureThreshold < 1) {
            throw new IllegalArgumentException(
                    "mm.circuit-breaker-failure-threshold must be >= 1, got " + circuitBreakerFailureThreshold);
        }
        if (circuitBreakerWindowMs < 100) {
            throw new IllegalArgumentException(
                    "mm.circuit-breaker-window-ms must be >= 100, got " + circuitBreakerWindowMs);
        }
        if (circuitBreakerCooldownMs < 1000) {
            throw new IllegalArgumentException(
                    "mm.circuit-breaker-cooldown-ms must be >= 1000, got " + circuitBreakerCooldownMs);
        }
    }

    private static void requireHttpUrl(String name, String value) {
        if (value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        URI uri;
        try {
            uri = URI.create(value);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(name + " must be a valid URL, got " + value, e);
        }
        String scheme = uri.getScheme();
        if (scheme == null || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))
                || uri.getHost() == null || uri.getHost().isBlank()) {
            throw new IllegalArgumentException(name + " must be an absolute http(s) URL, got " + value);
        }
    }

    /** The API key must never reach a log line, so the generated record {@code toString} is masked. */
    @Override
    public String toString() {
        return "MarketMakerProperties[exchangeUrl=" + exchangeUrl
                + ", marketDataUrl=" + marketDataUrl
                + ", apiKey=***"
                + ", refreshMs=" + refreshMs
                + ", initialDelayMs=" + initialDelayMs
                + ", spreadMinor=" + spreadMinor
                + ", levels=" + levels
                + ", levelSize=" + levelSize
                + ", fairK=" + fairK
                + ", fairH0=" + fairH0
                + ", fairMomentumWeight=" + fairMomentumWeight
                + ", fairMinMultiplier=" + fairMinMultiplier
                + ", fairMaxMultiplier=" + fairMaxMultiplier
                + ", repriceThresholdMinor=" + repriceThresholdMinor
                + ", skewStrength=" + skewStrength
                + ", maxPositionPerTicker=" + maxPositionPerTicker
                + ", hypeWindow=" + hypeWindow
                + ", hypeMaxAgeSeconds=" + hypeMaxAgeSeconds
                + ", cycleBudgetMs=" + cycleBudgetMs
                + ", connectTimeoutMs=" + connectTimeoutMs
                + ", requestTimeoutMs=" + requestTimeoutMs
                + ", maxBackoffSeconds=" + maxBackoffSeconds
                + ", maxRequestsPerSecond=" + maxRequestsPerSecond
                + ", failureBackoffMaxSeconds=" + failureBackoffMaxSeconds
                + ", repriceRelativeThreshold=" + repriceRelativeThreshold
                + ", circuitBreakerFailureThreshold=" + circuitBreakerFailureThreshold
                + ", circuitBreakerWindowMs=" + circuitBreakerWindowMs
                + ", circuitBreakerCooldownMs=" + circuitBreakerCooldownMs + "]";
    }
}
