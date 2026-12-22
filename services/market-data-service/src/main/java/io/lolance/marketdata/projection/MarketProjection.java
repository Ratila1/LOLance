package io.lolance.marketdata.projection;

import io.lolance.marketdata.ingestion.MarketIngestion;
import io.lolance.marketdata.storage.MarketQueries;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import tools.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

@Service
public class MarketProjection {
    private static final Logger LOG = LoggerFactory.getLogger(MarketProjection.class);
    private final MarketQueries queries;
    private final MarketIngestion ingestion;
    private final HypeCalculator calculator;
    private final FairPriceCalculator fairPrice;
    private final MarketStream stream;
    private final Clock clock;
    private final MeterRegistry metrics;
    private volatile MarketSnapshot current;
    private MarketIngestion.Revision revision;
    private List<JsonNode> instruments = List.of();
    private List<JsonNode> accounts = List.of();
    private Instant lastFullRead = Instant.EPOCH;
    private Instant lastRefresh = Instant.EPOCH;

    MarketProjection(MarketQueries queries, MarketIngestion ingestion, HypeCalculator calculator,
                     FairPriceCalculator fairPrice, MarketStream stream, Clock clock, MeterRegistry metrics) {
        this.queries = queries;
        this.ingestion = ingestion;
        this.calculator = calculator;
        this.fairPrice = fairPrice;
        this.stream = stream;
        this.clock = clock;
        this.metrics = metrics;
    }

    /** Checks whether the last successful snapshot is still within the readiness window. */
    public boolean fresh() {
        var snapshot = current;
        return snapshot != null && snapshot.asOf().plusSeconds(30).isAfter(clock.instant());
    }

    /** Supplies a snapshot only while it is recent enough to serve. */
    public MarketSnapshot current() {
        var snapshot = current;
        if (snapshot == null || !fresh()) {
            throw new IllegalStateException("Market data unavailable");
        }
        return snapshot;
    }

    /**
     * Updates changed parts of the snapshot and periodically reloads all inputs. Failed refreshes leave
     * the previous snapshot available.
     */
    @Scheduled(fixedDelay = 1000)
    void refresh() {
        Instant now = clock.instant();
        var target = ingestion.revision();
        long minute = now.toEpochMilli() / 60_000;
        if (target.equals(revision) && lastRefresh.plusSeconds(4).isAfter(now)
                && lastRefresh.toEpochMilli() / 60_000 == minute) {
            return;
        }
        try {
            boolean full = revision == null || !lastFullRead.plusSeconds(60).isAfter(now);
            boolean refreshAccounts = full || target.players() != revision.players()
                    || target.trades() != revision.trades();
            boolean refreshMemes = full || target.memes() != revision.memes();
            boolean refreshHype = full || target.hype() != revision.hype()
                    || lastRefresh.toEpochMilli() / 60_000 != minute;
            var results = Mono.zip(
                    refreshMemes ? queries.instruments() : Mono.just(instruments),
                    queries.quotes(now),
                    refreshHype ? queries.reactions(minute).map(rows -> calculator.histories(rows, minute))
                            : Mono.just(current.histories()),
                    refreshAccounts ? queries.portfolios() : Mono.just(accounts)).block(Duration.ofSeconds(18));
            var next = MarketSnapshot.build(now, results.getT1(), results.getT2(), results.getT3(),
                    results.getT4(), calculator, fairPrice);
            accounts = results.getT4();
            instruments = results.getT1();
            if (full) {
                lastFullRead = now;
            }
            var previous = current;
            current = next;
            revision = target;
            lastRefresh = now;
            stream.publish(previous, next);
        } catch (RuntimeException error) {
            metrics.counter("market.data.refresh.errors").increment();
            LOG.warn("Failed to refresh market snapshot", error);
        }
    }
}
