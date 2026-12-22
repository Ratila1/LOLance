CREATE TABLE IF NOT EXISTS trades_raw (
    tradeId UUID, ticker LowCardinality(String), sequence UInt64, priceMinor Int64,
    quantity Int64, buyerId UUID, sellerId UUID, kind LowCardinality(String), timeMs Int64
) ENGINE = ReplacingMergeTree ORDER BY (ticker, tradeId);

CREATE TABLE IF NOT EXISTS hype_raw (
    eventId UUID, ticker LowCardinality(String), reactionType LowCardinality(String),
    count Int64, source LowCardinality(String), timeMs Int64
) ENGINE = ReplacingMergeTree ORDER BY (ticker, eventId);

CREATE TABLE IF NOT EXISTS players (
    playerId UUID, displayName String, kind LowCardinality(String),
    initialBalanceMinor Int64, revision UInt64
) ENGINE = ReplacingMergeTree(revision) ORDER BY playerId;

CREATE TABLE IF NOT EXISTS instruments (
    ticker String, initialPriceMinor Int64, timeMs Int64, active UInt8, revision UInt64
) ENGINE = ReplacingMergeTree(revision) ORDER BY ticker;

CREATE MATERIALIZED VIEW IF NOT EXISTS candles_1m
ENGINE = ReplacingMergeTree ORDER BY (ticker, bucket, tradeId)
AS SELECT ticker, intDiv(timeMs, 60000) * 60000 AS bucket,
          tradeId, timeMs, sequence, priceMinor, quantity
FROM trades_raw WHERE kind = 'MATCH';

CREATE MATERIALIZED VIEW IF NOT EXISTS candles_5m
ENGINE = ReplacingMergeTree ORDER BY (ticker, bucket, tradeId)
AS SELECT ticker, intDiv(timeMs, 300000) * 300000 AS bucket,
          tradeId, timeMs, sequence, priceMinor, quantity
FROM trades_raw WHERE kind = 'MATCH';

CREATE MATERIALIZED VIEW IF NOT EXISTS candles_1h
ENGINE = ReplacingMergeTree ORDER BY (ticker, bucket, tradeId)
AS SELECT ticker, intDiv(timeMs, 3600000) * 3600000 AS bucket,
          tradeId, timeMs, sequence, priceMinor, quantity
FROM trades_raw WHERE kind = 'MATCH';
