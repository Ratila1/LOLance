package io.lolance.marketdata.storage;

import io.lolance.marketdata.TickerFormat;
import java.time.Instant;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import tools.jackson.databind.JsonNode;

@Component
public class MarketQueries {
    private final ClickHouse store;
    private final int feeBps;

    MarketQueries(ClickHouse store, @Value("${market.fees.bps:10}") int feeBps) {
        if (feeBps < 0 || feeBps > 1000) {
            throw new IllegalArgumentException("Invalid market fee bps: " + feeBps);
        }
        this.store = store;
        this.feeBps = feeBps;
    }

    /** Reads the latest match and reference prices used for price changes. */
    public Mono<List<JsonNode>> quotes(Instant now) {
        long millis = now.toEpochMilli();
        return store.query("""
                SELECT ticker, argMax(priceMinor, sequence) AS price, max(sequence) AS seq,
                       max(timeMs) AS lastMs, argMin(priceMinor, sequence) AS firstPrice,
                       argMaxIf(priceMinor, sequence, timeMs <= %1$d - 60000) AS p1,
                       argMaxIf(priceMinor, sequence, timeMs <= %1$d - 300000) AS p5,
                       argMaxIf(priceMinor, sequence, timeMs <= %1$d - 900000) AS p15,
                       argMaxIf(priceMinor, sequence, timeMs <= %1$d - 3600000) AS p60,
                       argMaxIf(priceMinor, sequence, timeMs <= %1$d - 86400000) AS p1440,
                       sumIf(quantity, timeMs > %1$d - 900000) AS volume
                FROM trades_raw FINAL WHERE kind = 'MATCH' GROUP BY ticker
                """.formatted(millis));
    }

    /** Keeps minute buckets for the last hour and folds earlier reactions into lifetime totals. */
    public Mono<List<JsonNode>> reactions(long minute) {
        // Older minutes contribute to lifetime totals as a single row per ticker.
        return store.query("""
                SELECT ticker, if(timeMs < %d, -1, intDiv(timeMs, 60000)) AS minute,
                       sumIf(count, reactionType = 'VIEW') AS views,
                       sumIf(count, reactionType = 'LIKE') AS likes,
                       sumIf(count, reactionType = 'REPOST') AS reposts
                FROM hype_raw FINAL GROUP BY ticker, minute
                """.formatted((minute - 59) * 60_000));
    }

    /** Reads the latest listing state, including delistings needed by the projection. */
    public Mono<List<JsonNode>> instruments() {
        return store.query("SELECT ticker, initialPriceMinor, timeMs, active FROM instruments FINAL");
    }

    /** Aggregates buyers and sellers separately and includes registered players with no trades. */
    public Mono<List<JsonNode>> portfolios() {
        return store.query("""
                SELECT playerId, displayName, initialBalanceMinor, ticker, shares, delta
                FROM (SELECT * FROM players FINAL WHERE kind IN ('BOT','HUMAN')) AS p
                LEFT JOIN (
                    SELECT side.1 AS playerId, ticker, sum(side.2) AS shares,
                           sum(-side.2 * priceMinor
                               - if(kind = 'MATCH',
                                    intDiv(priceMinor * quantity * %d + 9999, 10000), 0)) AS delta
                    FROM (SELECT * FROM trades_raw FINAL)
                    ARRAY JOIN [(buyerId, quantity), (sellerId, -quantity)] AS side
                    GROUP BY playerId, ticker
                ) AS trades USING (playerId)
                """.formatted(feeBps));
    }

    /** Returns the newest candles in chronological order after validating SQL inputs. */
    public Mono<List<JsonNode>> candles(String ticker, String interval, Instant from, Instant to, int limit) {
        // Only a whitelisted view name and ticker can reach the SQL text.
        if (!TickerFormat.isValid(ticker) || !List.of("1m","5m","1h").contains(interval)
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
