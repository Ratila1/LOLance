package io.lolance.marketmaker.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

import java.util.Objects;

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
        double maxAnchorStepRatio
) {

    public MarketMakerProperties(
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
            double repriceRelativeThreshold) {
        this(exchangeUrl, marketDataUrl, apiKey, refreshMs, initialDelayMs, spreadMinor, levels, levelSize,
                fairK, fairH0, repriceThresholdMinor, skewStrength, maxPositionPerTicker, hypeWindow,
                hypeMaxAgeSeconds, cycleBudgetMs, connectTimeoutMs, requestTimeoutMs, maxBackoffSeconds,
                maxRequestsPerSecond, failureBackoffMaxSeconds, repriceRelativeThreshold, 0.0);
    }

    @ConstructorBinding
    public MarketMakerProperties {
        Objects.requireNonNull(exchangeUrl, "mm.exchange-url must be set");
        Objects.requireNonNull(marketDataUrl, "mm.market-data-url must be set");
        apiKey = apiKey == null ? "" : apiKey;
        hypeWindow = (hypeWindow == null || hypeWindow.isBlank()) ? "5m" : hypeWindow;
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
        if (levelSize < 1) {
            throw new IllegalArgumentException("mm.level-size must be >= 1, got " + levelSize);
        }
        if (!Double.isFinite(fairK) || fairK < 0) {
            throw new IllegalArgumentException("mm.fair-k must be finite and >= 0, got " + fairK);
        }
        if (!Double.isFinite(fairH0) || fairH0 <= 0) {
            throw new IllegalArgumentException("mm.fair-h0 must be finite and > 0, got " + fairH0);
        }
        if (repriceThresholdMinor < 0) {
            throw new IllegalArgumentException(
                    "mm.reprice-threshold-minor must be >= 0, got " + repriceThresholdMinor);
        }
        if (!Double.isFinite(repriceRelativeThreshold) || repriceRelativeThreshold < 0 || repriceRelativeThreshold >= 1) {
            throw new IllegalArgumentException(
                    "mm.reprice-relative-threshold must be in [0, 1), got " + repriceRelativeThreshold);
        }
        if (!Double.isFinite(maxAnchorStepRatio) || maxAnchorStepRatio < 0 || maxAnchorStepRatio >= 1) {
            throw new IllegalArgumentException(
                    "mm.max-anchor-step-ratio must be in [0, 1), got " + maxAnchorStepRatio);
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
                + ", repriceRelativeThreshold=" + repriceRelativeThreshold + "]";
    }
}
