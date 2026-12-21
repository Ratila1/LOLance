package io.lolance.marketdata.projection;

import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations.TypedTuple;
import org.springframework.http.HttpStatus;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.Disposable;
import reactor.core.publisher.BufferOverflowStrategy;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import reactor.util.retry.Retry;
import tools.jackson.databind.ObjectMapper;

@Service
public class MarketStream {
    public record Update(String origin, String ticker, String type, String payload) {}
    record PriceTick(String ticker, long priceMinor, double change1mPct, double change24hPct, Instant ts,
                     long fairPriceMinor, double fairChange1mPct, double fairChange24hPct, boolean hasTrades) {}
    record HypeTick(String ticker, double index15m, double velocity, String trend,
                    HypeCalculator.Totals totals, Instant ts,
                    long fairPriceMinor, double fairChange1mPct, double fairChange24hPct, boolean hasTrades) {}

    private final String origin = UUID.randomUUID().toString();
    private final Sinks.Many<Update> updates = Sinks.many().multicast().directBestEffort();
    private final ReactiveStringRedisTemplate redis;
    private final HypeCalculator calculator;
    private final ObjectMapper json;
    private final MeterRegistry metrics;
    private final AtomicInteger connections = new AtomicInteger();
    private final int capacity;
    private final int maxConnections;
    private Disposable subscription;
    private Disposable publishing;

    MarketStream(ReactiveStringRedisTemplate redis, HypeCalculator calculator, ObjectMapper json,
                 MeterRegistry metrics, @Value("${market.stream.capacity}") int capacity,
                 @Value("${market.stream.max-connections}") int maxConnections) {
        this.redis = redis;
        this.calculator = calculator;
        this.json = json;
        this.metrics = metrics;
        this.capacity = capacity;
        this.maxConnections = maxConnections;
        metrics.gauge("market.data.sse.open", connections);
    }

    /** Subscribes to updates from other instances and reconnects to Redis after failures. */
    @PostConstruct
    void start() {
        subscription = redis.listenToPattern("quotes:*")
                .mapNotNull(message -> decode(message.getMessage()))
                .filter(update -> !origin.equals(update.origin()))
                .doOnNext(this::emit)
                .retryWhen(Retry.backoff(Long.MAX_VALUE, Duration.ofSeconds(1)).maxBackoff(Duration.ofSeconds(15))
                        .doBeforeRetry(retry -> metrics.counter("market.data.redis.errors").increment()))
                .subscribe();
    }

    /** Accepts only price and hype updates with a ticker and payload. */
    private Update decode(String body) {
        try {
            var update = json.readValue(body, Update.class);
            if (update.ticker() != null && update.payload() != null
                    && ("price".equals(update.type()) || "hype".equals(update.type()))) {
                return update;
            }
        } catch (RuntimeException invalid) {
            metrics.counter("market.data.redis.invalid").increment();
        }
        return null;
    }

    @PreDestroy
    void stop() {
        subscription.dispose();
        if (publishing != null) {
            publishing.dispose();
        }
        updates.tryEmitComplete();
    }

    /** Serializes writes to the shared sink because Redis and local updates arrive on different threads. */
    private synchronized void emit(Update update) {
        updates.tryEmitNext(update);
    }

    /** Streams ticker updates and heartbeats. Slow clients drop their oldest queued events. */
    public Flux<ServerSentEvent<String>> stream(Set<String> tickers) {
        return Flux.defer(() -> {
            if (connections.incrementAndGet() > maxConnections) {
                connections.decrementAndGet();
                return Flux.error(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Stream limit reached"));
            }
            Flux<ServerSentEvent<String>> events = updates.asFlux()
                    .filter(update -> tickers.isEmpty() || tickers.contains(update.ticker()))
                    .map(update -> ServerSentEvent.builder(update.payload()).event(update.type()).build());
            var heartbeat = Flux.interval(Duration.ofSeconds(15))
                    .map(tick -> ServerSentEvent.<String>builder().comment("heartbeat").build());
            return Flux.merge(events, heartbeat)
                    .onBackpressureBuffer(capacity, dropped -> metrics.counter("market.data.sse.dropped").increment(),
                            BufferOverflowStrategy.DROP_OLDEST)
                    .doFinally(signal -> connections.decrementAndGet());
        });
    }

    /** Sends local price and hype changes immediately and bounds concurrent Redis writes. */
    void publish(MarketSnapshot previous, MarketSnapshot next) {
        var writes = new ArrayList<Mono<?>>();
        var active = new HashSet<>(next.prices().keySet());
        active.addAll(next.histories().keySet());
        active.removeAll(next.delisted());
        for (String ticker : active) {
            var price = next.prices().get(ticker);
            var prior = previous == null ? null : previous.prices().get(ticker);
            if (price != null && (prior == null || price.sequence() != prior.sequence())) {
                var quote = price.quote();
                writes.add(broadcast(ticker, "price", new PriceTick(ticker, quote.lastPriceMinor(),
                        quote.change1mPct(), quote.change24hPct(), quote.asOf(),
                        quote.fairPriceMinor(), quote.fairChange1mPct(), quote.fairChange24hPct(), quote.hasTrades())));
            }
            var history = next.history(ticker);
            var old = previous == null ? null : previous.histories().get(ticker);
            if (!next.histories().containsKey(ticker)) {
                continue;
            }
            var hype = calculator.calculate(ticker, "15m", history, next.asOf());
            if (old == null || old.minute() != history.minute() || !old.totals().equals(history.totals())
                    || !Arrays.equals(old.weights(), history.weights())
                    || (price != null && (prior == null || price.quote().fairPriceMinor() != prior.quote().fairPriceMinor()))) {
                long fairMinor = price == null ? 0L : price.quote().fairPriceMinor();
                double fair1m = price == null ? 0.0 : price.quote().fairChange1mPct();
                double fair24h = price == null ? 0.0 : price.quote().fairChange24hPct();
                boolean hasTrades = price != null && price.quote().hasTrades();
                writes.add(broadcast(ticker, "hype", new HypeTick(ticker, hype.index(), hype.velocity(),
                        hype.trend(), hype.totals(), next.asOf(), fairMinor, fair1m, fair24h, hasTrades)));
                var totals = hype.totals();
                writes.add(redis.opsForHash().putAll("hype:" + ticker + ":totals",
                        Map.of("views", Long.toString(totals.views()), "likes", Long.toString(totals.likes()),
                                "reposts", Long.toString(totals.reposts()))));
            }
            writes.add(redis.opsForValue().set("hype:" + ticker + ":15m",
                    json.writeValueAsString(hype), Duration.ofSeconds(5)));
        }
        writes.add(leaderboard(next));
        // A slow Redis instance cannot build up an unbounded queue of old snapshots.
        if (publishing != null && !publishing.isDisposed()) {
            metrics.counter("market.data.redis.skipped").increment();
            return;
        }
        publishing = Flux.fromIterable(writes).flatMapDelayError(write -> write.then(), 32, 1).then()
                .timeout(Duration.ofSeconds(3))
                .subscribe(unused -> {}, error -> metrics.counter("market.data.redis.errors").increment());
    }

    /** Emits locally first so connected clients can still receive updates during a Redis outage. */
    private Mono<Long> broadcast(String ticker, String type, Object value) {
        var update = new Update(origin, ticker, type, json.writeValueAsString(value));
        emit(update);
        return redis.convertAndSend("quotes:" + ticker, json.writeValueAsString(update));
    }

    /** Builds a temporary sorted set and renames it once complete so readers see a full ranking. */
    private Mono<?> leaderboard(MarketSnapshot next) {
        String key = "lb:portfolio";
        if (next.leaderboard().isEmpty()) {
            return redis.delete(key);
        }
        String staging = key + ":" + UUID.randomUUID();
        var tuples = new HashSet<TypedTuple<String>>();
        for (var entry : next.leaderboard()) {
            tuples.add(TypedTuple.of(entry.playerId().toString(), (double) entry.portfolioValueMinor()));
        }
        return redis.opsForZSet().addAll(staging, tuples)
                .then(redis.expire(staging, Duration.ofSeconds(30)))
                .then(redis.rename(staging, key));
    }
}
