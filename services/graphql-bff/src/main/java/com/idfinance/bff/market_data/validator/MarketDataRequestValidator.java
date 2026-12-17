package com.idfinance.bff.market_data.validator;

import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

@Component
public class MarketDataRequestValidator {

    public static final int MAX_PAGE_LIMIT = 100;
    public static final int MAX_CANDLE_LIMIT = 1000;
    public static final int MAX_BATCH_TICKERS = 100;

    private static final Pattern TICKER_PATTERN = Pattern.compile("^[A-Z0-9][A-Z0-9-]{1,15}$");
    private static final Map<String, Integer> WINDOW_MINUTES = Map.of(
            "1m", 1,
            "5m", 5,
            "15m", 15,
            "1h", 60
    );
    private static final Set<String> CANDLE_INTERVALS = Set.of("1m", "5m", "1h");
    private static final Set<String> MOVER_SORTS = Set.of("price", "hype", "velocity");

    public void validateTicker(String ticker) {
        if (ticker == null || !TICKER_PATTERN.matcher(ticker).matches()) {
            throw new IllegalArgumentException("ticker must match ^[A-Z0-9][A-Z0-9-]{1,15}$");
        }
    }

    public void validateWindow(String window) {
        if (window == null || !WINDOW_MINUTES.containsKey(window)) {
            throw new IllegalArgumentException("window must be one of 1m, 5m, 15m, 1h");
        }
    }

    public void validateHype(String ticker, String window) {
        validateTicker(ticker);
        validateWindow(window);
    }

    public void validateHypeSeries(String ticker, String window, String step) {
        validateTicker(ticker);
        validateWindow(window);
        if (step == null || !WINDOW_MINUTES.containsKey(step)) {
            throw new IllegalArgumentException("step must be one of 1m, 5m, 15m, 1h");
        }
        if (WINDOW_MINUTES.get(step) > WINDOW_MINUTES.get(window)) {
            throw new IllegalArgumentException("step must not exceed window");
        }
    }

    public void validateCandles(String ticker, String interval, String from, String to, int limit) {
        validateTicker(ticker);
        if (interval == null || !CANDLE_INTERVALS.contains(interval)) {
            throw new IllegalArgumentException("interval must be one of 1m, 5m, 1h");
        }
        if (limit < 1 || limit > MAX_CANDLE_LIMIT) {
            throw new IllegalArgumentException("limit must be between 1 and " + MAX_CANDLE_LIMIT);
        }
        Instant parsedFrom = parseInstant(from, "from");
        Instant parsedTo = parseInstant(to, "to");
        if (parsedFrom != null && parsedTo != null && !parsedFrom.isBefore(parsedTo)) {
            throw new IllegalArgumentException("from must be before to");
        }
    }

    public void validateTopMovers(String window, String by, int limit, int offset) {
        if ("24h".equals(window)) {
            if (!"price".equals(by)) {
                throw new IllegalArgumentException("24h is supported for price sorting only");
            }
        } else {
            validateWindow(window);
        }
        if (by == null || !MOVER_SORTS.contains(by)) {
            throw new IllegalArgumentException("by must be one of price, hype, velocity");
        }
        if (limit < 1 || limit > MAX_PAGE_LIMIT) {
            throw new IllegalArgumentException("limit must be between 1 and " + MAX_PAGE_LIMIT);
        }
        if (offset < 0) {
            throw new IllegalArgumentException("offset must be greater than or equal to 0");
        }
    }

    public void validateLeaderboard(int limit) {
        if (limit < 1 || limit > MAX_PAGE_LIMIT) {
            throw new IllegalArgumentException("limit must be between 1 and " + MAX_PAGE_LIMIT);
        }
    }

    public List<String> normalizeTickers(List<String> tickers) {
        if (tickers == null || tickers.isEmpty()) {
            throw new IllegalArgumentException("tickers are required");
        }
        if (tickers.size() > MAX_BATCH_TICKERS) {
            throw new IllegalArgumentException("tickers must contain at most " + MAX_BATCH_TICKERS + " values");
        }
        Set<String> normalized = new LinkedHashSet<>();
        for (String ticker : tickers) {
            if (ticker == null || ticker.isBlank()) {
                throw new IllegalArgumentException("ticker must not be blank");
            }
            String trimmed = ticker.trim();
            validateTicker(trimmed);
            normalized.add(trimmed);
        }
        return List.copyOf(normalized);
    }

    public String joinTickers(List<String> tickers) {
        return String.join(",", normalizeTickers(tickers));
    }

    private Instant parseInstant(String value, String field) {
        if (value == null) {
            return null;
        }
        if (value.isBlank()) {
            throw new IllegalArgumentException(field + " must be a valid ISO-8601 instant");
        }
        try {
            return Instant.parse(value);
        } catch (DateTimeParseException ex) {
            throw new IllegalArgumentException(field + " must be a valid ISO-8601 instant");
        }
    }
}
