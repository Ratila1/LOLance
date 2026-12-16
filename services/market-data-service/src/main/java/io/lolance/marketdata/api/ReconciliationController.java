package io.lolance.marketdata.api;

import io.lolance.marketdata.projection.MarketProjection;
import io.lolance.marketdata.projection.MarketSnapshot;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Mono;
import tools.jackson.databind.JsonNode;

@RestController
class ReconciliationController {
    record Difference(UUID playerId, String reason) {}
    record Result(Instant asOf, boolean positionsCompared, List<Difference> differences) {}

    private final WebClient exchange;
    private final MarketProjection projection;
    private final AtomicInteger differentPlayers = new AtomicInteger();

    ReconciliationController(MarketProjection projection, WebClient.Builder builder,
                             @Value("${market.exchange-url}") String url,
                             @Value("${INTERNAL_TOKEN:}") String token, MeterRegistry metrics) {
        this.projection = projection;
        exchange = builder.baseUrl(url).defaultHeader("X-Internal-Token", token)
                .codecs(codecs -> codecs.defaultCodecs().maxInMemorySize(8 * 1024 * 1024)).build();
        metrics.gauge("market.data.reconcile.diff.players", differentPlayers);
    }

    /** Fetches the exchange snapshot, falling back to the alternate path only on 404. */
    @PostMapping("/admin/leaderboard/reconcile")
    Mono<Result> reconcile() {
        return fetch("/internal/reconcile/portfolios")
                .onErrorResume(WebClientResponseException.NotFound.class,
                        error -> fetch("/api/internal/reconcile/portfolios"))
                .timeout(Duration.ofSeconds(5))
                .map(rows -> compare(projection.current(), rows))
                .doOnNext(result -> differentPlayers.set(result.differences().size()))
                .onErrorMap(error -> new IllegalStateException("Exchange snapshot unavailable", error));
    }

    /** Reads one Exchange snapshot and treats an empty HTTP body as an error. */
    private Mono<JsonNode> fetch(String path) {
        return exchange.get().uri(path).retrieve().bodyToMono(JsonNode.class)
                .switchIfEmpty(Mono.error(new IllegalStateException("Empty exchange snapshot")));
    }

    /** Checks balances and available positions and identifies players missing on either side. */
    static Result compare(MarketSnapshot snapshot, JsonNode response) {
        JsonNode rows = response.isArray() ? response : response.get("items");
        if (rows == null || !rows.isArray()) {
            throw new IllegalStateException("Unexpected portfolio response");
        }
        boolean positionsCompared = true;
        var differences = new ArrayList<Difference>();
        Set<UUID> missing = new HashSet<>(snapshot.accounts().keySet());
        for (var row : rows) {
            if (Set.of("SYSTEM", "MARKET_MAKER").contains(row.path("kind").asString(""))) {
                continue;
            }
            UUID id = UUID.fromString(row.get("playerId").asString());
            missing.remove(id);
            var expected = snapshot.accounts().get(id);
            var positions = row.path("positions");
            positionsCompared &= positions.isArray();
            if (expected == null) {
                differences.add(new Difference(id, "MISSING_REGISTRATION"));
                continue;
            }
            // Exchange's current flat response includes reserved funds in balanceMinor.
            long cash = row.has("cashMinor") ? row.get("cashMinor").asLong() : row.get("balanceMinor").asLong();
            if (cash != expected.cashMinor()) {
                differences.add(new Difference(id, "CASH"));
            } else if (positions.isArray()) {
                Map<String, Long> actual = new TreeMap<>();
                for (var position : positions) {
                    long quantity = position.get("quantity").asLong();
                    if (quantity != 0) {
                        actual.put(position.get("ticker").asString(), quantity);
                    }
                }
                if (!expected.positions().equals(actual)) {
                    differences.add(new Difference(id, "POSITIONS"));
                }
            }
        }
        missing.forEach(id -> differences.add(new Difference(id, "MISSING_IN_EXCHANGE")));
        return new Result(snapshot.asOf(), positionsCompared, differences);
    }
}
