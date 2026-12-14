package io.lolance.marketdata;

import java.time.Instant;
import java.util.List;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import tools.jackson.databind.JsonNode;

@Component
class MarketQueries {
    private final ClickHouse store;

    MarketQueries(ClickHouse store) {
        this.store = store;
    }

    Mono<List<JsonNode>> quotes(Instant now) {
        long millis = now.toEpochMilli();
        return store.query("""
                SELECT ticker, argMax(priceMinor, sequence) AS price, max(sequence) AS seq,
                       max(timeMs) AS lastMs, argMin(priceMinor, sequence) AS firstPrice,
                       argMaxIf(priceMinor, sequence, timeMs <= %1$d - 60000) AS p1,
                       argMaxIf(priceMinor, sequence, timeMs <= %1$d - 300000) AS p5,
                       argMaxIf(priceMinor, sequence, timeMs <= %1$d - 900000) AS p15,
                       argMaxIf(priceMinor, sequence, timeMs <= %1$d - 3600000) AS p60,
                       sumIf(quantity, timeMs > %1$d - 900000) AS volume
                FROM trades_raw FINAL WHERE kind = 'MATCH' GROUP BY ticker
                """.formatted(millis));
    }

    Mono<List<JsonNode>> reactions(long minute) {
        // Older minutes contribute to lifetime totals as a single row per ticker.
        return store.query("""
                SELECT ticker, if(timeMs < %d, -1, intDiv(timeMs, 60000)) AS minute,
                       sumIf(count, reactionType = 'VIEW') AS views,
                       sumIf(count, reactionType = 'LIKE') AS likes,
                       sumIf(count, reactionType = 'REPOST') AS reposts
                FROM hype_raw FINAL GROUP BY ticker, minute
                """.formatted((minute - 59) * 60_000));
    }

    Mono<List<JsonNode>> instruments() {
        return store.query("SELECT ticker, initialPriceMinor, timeMs, active FROM instruments FINAL");
    }

    Mono<List<JsonNode>> portfolios() {
        return store.query("""
                SELECT playerId, displayName, initialBalanceMinor, ticker, shares, delta
                FROM (SELECT * FROM players FINAL WHERE kind IN ('BOT','HUMAN')) AS p
                LEFT JOIN (
                    SELECT side.1 AS playerId, ticker, sum(side.2) AS shares,
                           sum(-side.2 * priceMinor) AS delta
                    FROM (SELECT * FROM trades_raw FINAL)
                    ARRAY JOIN [(buyerId, quantity), (sellerId, -quantity)] AS side
                    GROUP BY playerId, ticker
                ) AS trades USING (playerId)
                """);
    }

    Mono<List<JsonNode>> candles(String ticker, String interval, Instant from, Instant to, int limit) {
        // Only a whitelisted view name and ticker can reach the SQL text.
        if (!EventDecoder.TICKER.matcher(ticker).matches() || !List.of("1m","5m","1h").contains(interval)
                || limit < 1 || limit > 1000 || !from.isBefore(to)) {
            throw new IllegalArgumentException("Invalid candle range");
        }
        return store.query("""
                SELECT ticker, '%s' AS `interval`,
                       formatDateTime(toDateTime(intDiv(bucket,1000), 'UTC'), '%%FT%%TZ') AS openTime,
                       argMin(priceMinor, tuple(timeMs, sequence)) AS open, max(priceMinor) AS high,
                       min(priceMinor) AS low, argMax(priceMinor, tuple(timeMs, sequence)) AS close,
                       sum(quantity) AS volume, count() AS trades
                FROM candles_%s FINAL
                WHERE ticker = '%s' AND bucket >= %d AND bucket < %d
                GROUP BY ticker, bucket ORDER BY bucket DESC LIMIT %d
                """.formatted(interval, interval, ticker, from.toEpochMilli(), to.toEpochMilli(), limit))
                .map(List::reversed);
    }
}
