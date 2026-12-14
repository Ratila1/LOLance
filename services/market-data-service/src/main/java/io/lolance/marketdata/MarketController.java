package io.lolance.marketdata;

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
    private final MarketStream stream;

    MarketController(MarketProjection projection, MarketQueries queries, HypeCalculator calculator, MarketStream stream) {
        this.projection = projection;
        this.queries = queries;
        this.calculator = calculator;
        this.stream = stream;
    }

    @GetMapping("/quotes")
    List<MarketSnapshot.Quote> quotes() {
        return projection.current().prices().values().stream().map(MarketSnapshot.Price::quote)
                .sorted(Comparator.comparing(MarketSnapshot.Quote::ticker)).toList();
    }

    @GetMapping(value = "/quotes/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    Flux<ServerSentEvent<String>> stream(@RequestParam(required = false) String tickers) {
        return stream.stream(tickers == null ? Set.of() : tickers(tickers));
    }

    @GetMapping("/candles/{ticker}")
    Mono<List<JsonNode>> candles(@PathVariable String ticker, @RequestParam(defaultValue = "1m") String interval,
                                 @RequestParam(required = false) Instant from, @RequestParam(required = false) Instant to,
                                 @RequestParam(defaultValue = "100") int limit) {
        return queries.candles(ticker, interval, from == null ? Instant.EPOCH : from,
                to == null ? Instant.ofEpochMilli(Long.MAX_VALUE) : to, limit);
    }

    @GetMapping("/hype/{ticker}")
    HypeCalculator.Hype hype(@PathVariable String ticker, @RequestParam(defaultValue = "15m") String window) {
        validate(ticker);
        var snapshot = projection.current();
        return calculator.calculate(ticker, window, snapshot.history(ticker), snapshot.asOf());
    }

    @GetMapping("/hype")
    HypeBatch batch(@RequestParam String tickers, @RequestParam(defaultValue = "15m") String window) {
        var snapshot = projection.current();
        return new HypeBatch(tickers(tickers).stream()
                .map(ticker -> calculator.calculate(ticker, window, snapshot.history(ticker), snapshot.asOf()))
                .toList());
    }

    @GetMapping("/hype/{ticker}/series")
    HypeCalculator.Series series(@PathVariable String ticker, @RequestParam(defaultValue = "1h") String window,
                                 @RequestParam(defaultValue = "1m") String step) {
        validate(ticker);
        return calculator.series(ticker, projection.current().history(ticker), window, step);
    }

    @GetMapping("/analytics/top-movers")
    Movers top(@RequestParam(defaultValue = "15m") String window,
               @RequestParam(defaultValue = "price") String by, @RequestParam(defaultValue = "10") int limit,
               @RequestParam(defaultValue = "0") int offset) {
        checkPage(limit, offset);
        HypeCalculator.minutes(window);
        Comparator<Mover> order = switch (by) {
            case "price" -> Comparator.comparingDouble(Mover::changePct);
            case "hype" -> Comparator.comparingDouble(Mover::hypeIndex);
            case "velocity" -> Comparator.comparingDouble(Mover::velocity);
            default -> throw new IllegalArgumentException("Invalid sorting");
        };
        var snapshot = projection.current();
        var rows = snapshot.prices().values().stream().map(price -> {
            String ticker = price.quote().ticker();
            var hype = calculator.calculate(ticker, window, snapshot.history(ticker), snapshot.asOf());
            return new Mover(ticker, price.change(window), price.quote().lastPriceMinor(),
                    hype.index(), hype.velocity(), hype.trend());
        }).sorted(order.reversed().thenComparing(Mover::ticker)).skip(offset).limit(limit).toList();
        return new Movers(window, rows);
    }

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

    private static Set<String> tickers(String input) {
        String[] parts = input.split(",", -1);
        if (parts.length > 100) {
            throw new IllegalArgumentException("Too many tickers");
        }
        Arrays.stream(parts).forEach(MarketController::validate);
        return new LinkedHashSet<>(List.of(parts));
    }

    private static void validate(String ticker) {
        if (!EventDecoder.TICKER.matcher(ticker).matches()) {
            throw new IllegalArgumentException("Invalid ticker");
        }
    }
}
