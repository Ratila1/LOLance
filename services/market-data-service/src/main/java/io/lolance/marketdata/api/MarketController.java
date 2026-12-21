package io.lolance.marketdata.api;

import io.lolance.marketdata.TickerFormat;
import io.lolance.marketdata.projection.FairPriceCalculator;
import io.lolance.marketdata.projection.HypeCalculator;
import io.lolance.marketdata.projection.MarketProjection;
import io.lolance.marketdata.projection.MarketSnapshot;
import io.lolance.marketdata.projection.MarketStream;
import io.lolance.marketdata.storage.MarketQueries;
import java.time.Instant;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/api")
class MarketController {
    record HypeBatch(List<HypeCalculator.Hype> items) {}
    record Mover(String ticker, double changePct, long lastPriceMinor, double hypeIndex,
                 double velocity, String trend) {}
    record Movers(String window, List<Mover> items) {}
    record Leaderboard(Instant asOf, List<MarketSnapshot.Entry> entries) {}

    private final MarketProjection projection;
    private final MarketQueries queries;
    private final HypeCalculator calculator;
    private final FairPriceCalculator fairPrice;
    private final MarketStream stream;

    MarketController(MarketProjection projection, MarketQueries queries, HypeCalculator calculator,
                     FairPriceCalculator fairPrice, MarketStream stream) {
        this.projection = projection;
        this.queries = queries;
        this.calculator = calculator;
        this.fairPrice = fairPrice;
        this.stream = stream;
    }

    /** Lists the current public quotes in ticker order. */
    @GetMapping("/quotes")
    List<MarketSnapshot.Quote> quotes() {
        return projection.current().prices().values().stream().map(MarketSnapshot.Price::quote)
                .sorted(Comparator.comparing(MarketSnapshot.Quote::ticker)).toList();
    }

    /** Returns indicative fair-price OHLC candles derived from the 60-minute hype history. */
    @GetMapping("/quotes/{ticker}/series")
    List<FairPriceCalculator.Candle> quoteSeries(@PathVariable String ticker,
                                                 @RequestParam(defaultValue = "1m") String interval,
                                                 @RequestParam(defaultValue = "60") int limit) {
        validate(ticker);
        if (!List.of("1m", "5m", "1h").contains(interval) || limit < 1 || limit > 1000) {
            throw new IllegalArgumentException("Invalid candle range");
        }
        var snapshot = projection.current();
        var price = snapshot.prices().get(ticker);
        if (price == null) {
            return List.of();
        }
        return fairPrice.series(ticker, price.quote().lastPriceMinor(), price.listedAtMs(),
                snapshot.history(ticker), calculator, interval, limit);
    }

    /** Opens a live feed for the requested tickers or all tickers when no filter is supplied. */
    @GetMapping(value = "/quotes/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    Flux<ServerSentEvent<String>> stream(@RequestParam(required = false) String tickers) {
        return stream.stream(tickers == null ? Set.of() : parseTickers(tickers));
    }

    /** Uses open-ended bounds when either side of the candle range is omitted. */
    @GetMapping("/candles/{ticker}")
    Mono<List<JsonNode>> candles(@PathVariable String ticker, @RequestParam(defaultValue = "1m") String interval,
                                 @RequestParam(required = false) Instant from, @RequestParam(required = false) Instant to,
                                 @RequestParam(defaultValue = "100") int limit) {
        return queries.candles(ticker, interval, from == null ? Instant.EPOCH : from,
                to == null ? Instant.ofEpochMilli(Long.MAX_VALUE) : to, limit);
    }

    /** Calculates the requested hype window from the current market snapshot. */
    @GetMapping("/hype/{ticker}")
    HypeCalculator.Hype hype(@PathVariable String ticker, @RequestParam(defaultValue = "15m") String window) {
        validate(ticker);
        var snapshot = projection.current();
        return calculator.calculate(ticker, window, snapshot.history(ticker), snapshot.asOf());
    }

    /** Calculates the requested tickers against the same snapshot timestamp. */
    @GetMapping("/hype")
    HypeBatch batch(@RequestParam String tickers, @RequestParam(defaultValue = "15m") String window) {
        var snapshot = projection.current();
        return new HypeBatch(parseTickers(tickers).stream()
                .map(ticker -> calculator.calculate(ticker, window, snapshot.history(ticker), snapshot.asOf()))
                .toList());
    }

    /** Returns historical hype points for the requested ticker and step. */
    @GetMapping("/hype/{ticker}/series")
    HypeCalculator.Series series(@PathVariable String ticker, @RequestParam(defaultValue = "1h") String window,
                                 @RequestParam(defaultValue = "1m") String step) {
        validate(ticker);
        return calculator.series(ticker, projection.current().history(ticker), window, step);
    }

    /** Ranks public quotes by the requested metric, breaks ties by ticker and applies pagination. */
    @GetMapping("/analytics/top-movers")
    Movers top(@RequestParam(defaultValue = "15m") String window,
               @RequestParam(defaultValue = "price") String by, @RequestParam(defaultValue = "10") int limit,
               @RequestParam(defaultValue = "0") int offset) {
        checkPage(limit, offset);
        boolean daily = "24h".equals(window);
        if (daily && !"price".equals(by)) {
            throw new IllegalArgumentException("24h is supported for price sorting only");
        }
        // Daily movers use a 24h price reference and the existing 1h hype window.
        String hypeWindow = daily ? "1h" : window;
        HypeCalculator.minutes(hypeWindow);
        Comparator<Mover> order = switch (by) {
            case "price" -> Comparator.comparingDouble(Mover::changePct);
            case "hype" -> Comparator.comparingDouble(Mover::hypeIndex);
            case "velocity" -> Comparator.comparingDouble(Mover::velocity);
            default -> throw new IllegalArgumentException("Invalid sorting");
        };
        var snapshot = projection.current();
        var rows = snapshot.prices().values().stream().map(price -> {
            String ticker = price.quote().ticker();
            var hype = calculator.calculate(ticker, hypeWindow, snapshot.history(ticker), snapshot.asOf());
            return new Mover(ticker, price.change(window), price.quote().lastPriceMinor(),
                    hype.index(), hype.velocity(), hype.trend());
        }).sorted(order.reversed().thenComparing(Mover::ticker)).skip(offset).limit(limit).toList();
        return new Movers(window, rows);
    }

    /** Returns the first entries from the snapshot's already ranked portfolios. */
    @GetMapping("/leaderboard")
    Leaderboard leaderboard(@RequestParam(defaultValue = "50") int limit) {
        checkPage(limit, 0);
        var snapshot = projection.current();
        return new Leaderboard(snapshot.asOf(), snapshot.leaderboard().stream().limit(limit).toList());
    }

    private static void checkPage(int limit, int offset) {
        if (limit < 1 || limit > 100 || offset < 0) {
            throw new IllegalArgumentException("Invalid pagination");
        }
    }

    /** Validates the comma-separated list and removes duplicates while preserving request order. */
    private static Set<String> parseTickers(String input) {
        String[] parts = input.split(",", -1);
        if (parts.length > 100) {
            throw new IllegalArgumentException("Too many tickers");
        }
        Arrays.stream(parts).forEach(MarketController::validate);
        return new LinkedHashSet<>(List.of(parts));
    }

    private static void validate(String ticker) {
        if (!TickerFormat.isValid(ticker)) {
            throw new IllegalArgumentException("Invalid ticker");
        }
    }
}
