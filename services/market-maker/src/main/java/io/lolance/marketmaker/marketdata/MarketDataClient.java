package io.lolance.marketmaker.marketdata;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import io.lolance.marketmaker.config.MarketMakerProperties;
import io.lolance.marketmaker.http.Deadline;
import io.lolance.marketmaker.http.HttpSupport;
import io.lolance.marketmaker.http.HttpTransport;
import io.lolance.marketmaker.http.RawResponse;
import io.lolance.marketmaker.http.TransportException;
import io.lolance.marketmaker.time.TimeSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;

import java.net.URI;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
* Reads the hype index and momentum from market-data: {@code GET /api/hype?tickers=A,B&window=5m} (§10.2).
 *
 * <p>Market-data is a soft dependency: any failure yields no hype and the engine quotes with
 * {@code hype = 0} (fair price = base). Degradation is never silent, though: a ticker missing from
 * the batch, a stale {@code computedAt} or a non-200 answer is logged, because quoting at
 * {@code hype = 0} for the wrong reason is indistinguishable from a quiet market.</p>
 *
 * <p>The batch response shape is {@code {"items":[{"ticker":"STONKS","index":412.5,
 * "velocity":1.8,...}]}}; the index is read as {@code index}, falling back to {@code hype} /
 * {@code hypeIndex} for alternative producers. {@link HypeSignal#velocity()} is the current minute
 * divided by its 15-minute average and drives the momentum term of the fair-price formula.</p>
 */
@Component
public class MarketDataClient {

    private static final Logger log = LoggerFactory.getLogger(MarketDataClient.class);
    private static final int MAX_BATCH_TICKERS = 100;

    /** Hype index and its short-term momentum for one ticker. */
    public record HypeSignal(double index, double velocity) {
        public static final HypeSignal ZERO = new HypeSignal(0.0, 1.0);
    }

    private final HttpTransport transport;
    private final TimeSource time;
    private final String baseUrl;
    private final String window;
    private final Duration requestTimeout;
    private final Duration maxAge;

    public MarketDataClient(MarketMakerProperties properties, HttpTransport transport, TimeSource time) {
        this.transport = transport;
        this.time = time;
        this.baseUrl = HttpSupport.stripTrailingSlash(properties.marketDataUrl());
        this.window = properties.hypeWindow();
        this.requestTimeout = Duration.ofMillis(properties.requestTimeoutMs());
        this.maxAge = Duration.ofSeconds(properties.hypeMaxAgeSeconds());
    }

    /**
     * @return hype signal per ticker; empty when market-data is unavailable or answers garbage.
     *         Tickers that are absent from the batch, or whose index is older than
     *         {@code mm.hype-max-age-seconds}, are reported and left out of the map.
     */
    public Map<String, HypeSignal> fetchHype(Collection<String> tickers, Deadline deadline) {
        List<String> requested = tickers == null ? List.of() : tickers.stream()
                .filter(ticker -> ticker != null && !ticker.isBlank())
                .distinct()
                .sorted()
                .toList();
        Map<String, HypeSignal> result = new HashMap<>();
        for (int offset = 0; offset < requested.size() && !deadline.expired(); offset += MAX_BATCH_TICKERS) {
            var batch = requested.subList(offset, Math.min(offset + MAX_BATCH_TICKERS, requested.size()));
            result.putAll(fetchBatch(batch, deadline));
        }
        long missing = requested.stream().filter(ticker -> !result.containsKey(ticker)).count();
        if (missing > 0) {
            log.warn("reason=hype_missing missing_count={} requested_count={} quoting_at_base=true",
                    missing, requested.size());
        }
        return Map.copyOf(result);
    }

    /** Reads one API-sized batch using the original cycle deadline. */
    private Map<String, HypeSignal> fetchBatch(List<String> requested, Deadline deadline) {
        URI uri = URI.create(baseUrl + "/api/hype?tickers=" + HttpSupport.encodeQuery(String.join(",", requested))
                + "&window=" + HttpSupport.encodeQuery(window));
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri)
                .header("Accept", "application/json")
                .GET();
        RawResponse response;
        try {
            response = transport.send(builder, requestTimeout, deadline);
        } catch (TransportException e) {
            log.debug("reason=hype_unavailable code={}", e.code());
            return Map.of();
        } catch (Deadline.Exceeded e) {
            log.debug("reason=hype_skipped operation={}", e.operation());
            return Map.of();
        }
        if (response.status() != 200) {
            log.debug("reason=hype_http_status status={}", response.status());
            return Map.of();
        }
        var result = fresh(parse(response.body()));
        result.keySet().retainAll(requested);
        return result;
    }

    private Map<String, HypeSignal> fresh(Map<String, HypeSample> parsed) {
        Map<String, HypeSignal> result = new HashMap<>();
        Instant now = time.now();
        for (Map.Entry<String, HypeSample> entry : parsed.entrySet()) {
            HypeSample sample = entry.getValue();
            if (sample.computedAt() != null && sample.computedAt().isBefore(now.minus(maxAge))) {
                log.warn("ticker={} reason=hype_stale computed_at={} max_age_s={}",
                        entry.getKey(), sample.computedAt(), maxAge.toSeconds());
                continue;
            }
            result.put(entry.getKey(), new HypeSignal(sample.index(), sample.velocity()));
        }
        return result;
    }

    private Map<String, HypeSample> parse(String body) {
        if (body == null || body.isBlank()) {
            return Map.of();
        }
        HypeBatch batch;
        try {
            batch = transport.json().readValue(body, HypeBatch.class);
        } catch (JacksonException e) {
            log.debug("reason=hype_invalid_json");
            return Map.of();
        }
        if (batch == null || batch.items() == null) {
            return Map.of();
        }
        Map<String, HypeSample> result = new HashMap<>();
        for (HypeItem item : batch.items()) {
            if (item == null || item.ticker() == null || item.ticker().isBlank()) {
                continue;
            }
            Double index = firstFinite(item.index(), item.hype(), item.hypeIndex());
            if (index != null) {
                double velocity = item.velocity() == null ? 1.0 : item.velocity();
                result.put(item.ticker(), new HypeSample(index, velocity, parseInstant(item.computedAt())));
            }
        }
        return result;
    }

    private static Instant parseInstant(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Instant.parse(value);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static Double firstFinite(Double... candidates) {
        for (Double candidate : candidates) {
            if (candidate != null && Double.isFinite(candidate)) {
                return candidate;
            }
        }
        return null;
    }

    private record HypeSample(double index, double velocity, Instant computedAt) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record HypeBatch(List<HypeItem> items) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record HypeItem(
            String ticker,
            Double index,
            Double hype,
            Double hypeIndex,
            Double velocity,
            String computedAt
    ) {
    }
}
