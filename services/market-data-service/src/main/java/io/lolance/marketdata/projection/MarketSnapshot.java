package io.lolance.marketdata.projection;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

public record MarketSnapshot(Instant asOf, Map<String, Price> prices, Map<String, HypeCalculator.History> histories,
                      Map<UUID, Portfolio> accounts, List<Entry> leaderboard, Set<String> delisted) {
    public record Quote(String ticker, long lastPriceMinor, double change1mPct, double change15mPct,
                 double change24hPct, long volume15m, Instant asOf,
                 long fairPriceMinor, double fairChange1mPct, double fairChange15mPct,
                 double fairChange24hPct, boolean hasTrades, long initialPriceMinor) {}
    public record Price(Quote quote, double change5m, double change1h, long sequence, long listedAtMs) {
        public double change(String window) {
            return switch (window) {
                case "1m" -> quote.change1mPct();
                case "5m" -> change5m;
                case "15m" -> quote.change15mPct();
                case "1h" -> change1h;
                case "24h" -> quote.change24hPct();
                default -> throw new IllegalArgumentException("Invalid window");
            };
        }
    }
    public record Portfolio(UUID playerId, String displayName, long cashMinor, Map<String, Long> positions) {}
    public record Entry(int rank, UUID playerId, String displayName, long portfolioValueMinor,
                 long cashMinor, long positionsValueMinor) {}

    /** Uses the initial price when the requested window has no reference trade. */
    private static double change(long price, long reference, long fallback) {
        long base = reference > 0 ? reference : fallback;
        return base == 0 ? 0 : (price - base) * 100.0 / base;
    }

    /**
     * Builds one view of prices and portfolios. Delisted prices stay available for valuation until the
     * leaderboard is calculated.
     */
    static MarketSnapshot build(Instant now, List<JsonNode> instruments, List<JsonNode> trades,
                                Map<String, HypeCalculator.History> histories, List<JsonNode> balances,
                                HypeCalculator calculator, FairPriceCalculator fairPrice) {
        Map<String, Price> prices = new TreeMap<>();
        Set<String> removed = new HashSet<>();
        applyListings(instruments, prices, removed);
        applyTrades(trades, prices);
        applyFairPrices(now, prices, histories, calculator, fairPrice);
        var accounts = readPortfolios(balances);
        var entries = rankPortfolios(accounts, prices);
        removed.forEach(prices::remove);
        return new MarketSnapshot(now, Map.copyOf(prices), histories, Map.copyOf(accounts),
                List.copyOf(entries), Set.copyOf(removed));
    }

    /** Seeds quotes from listing prices and remembers tickers to hide from the public quote list. */
    private static void applyListings(List<JsonNode> instruments, Map<String, Price> prices, Set<String> removed) {
        for (var item : instruments) {
            String ticker = item.get("ticker").asString();
            if (item.get("active").asInt() == 0) {
                removed.add(ticker);
            } else {
                long initial = item.get("initialPriceMinor").asLong();
                long listedAtMs = item.get("timeMs").asLong();
                var quote = new Quote(ticker, initial, 0, 0, 0, 0,
                        Instant.ofEpochMilli(listedAtMs), initial, 0, 0, 0, false, initial);
                prices.put(ticker, new Price(quote, 0, 0, -1, listedAtMs));
            }
        }
    }

    /**
     * Replaces listing quotes with the latest completed trades and computes changes against the
     * reference prices.
     */
    private static void applyTrades(List<JsonNode> trades, Map<String, Price> prices) {
        for (var row : trades) {
            String ticker = row.get("ticker").asString();
            long price = row.get("price").asLong();
            Price existing = prices.get(ticker);
            long initial = existing != null ? existing.quote().initialPriceMinor() : row.get("firstPrice").asLong();
            long listedAtMs = existing != null ? existing.listedAtMs() : row.get("lastMs").asLong();
            var quote = new Quote(ticker, price, change(price, row.get("p1").asLong(), initial),
                    change(price, row.get("p15").asLong(), initial),
                    change(price, row.get("p1440").asLong(), initial), row.get("volume").asLong(),
                    Instant.ofEpochMilli(row.get("lastMs").asLong()),
                    price, 0, 0, 0, true, initial);
            prices.put(ticker, new Price(quote, change(price, row.get("p5").asLong(), initial),
                    change(price, row.get("p60").asLong(), initial), row.get("seq").asLong(), listedAtMs));
        }
    }

    /** Computes indicative fair-price quotes from current hype without modifying traded prices. */
    private static void applyFairPrices(Instant now, Map<String, Price> prices,
                                        Map<String, HypeCalculator.History> histories,
                                        HypeCalculator calculator, FairPriceCalculator fairPrice) {
        long minute = now.toEpochMilli() / 60_000;
        String window = fairPrice.hypeWindow();
        for (var entry : new ArrayList<>(prices.entrySet())) {
            String ticker = entry.getKey();
            Price current = entry.getValue();
            Quote q = current.quote();
            var history = histories.getOrDefault(ticker, HypeCalculator.History.empty(minute));
            var hype = calculator.calculate(ticker, window, history, now);
            long base = q.initialPriceMinor();
            long fairNow = fairPrice.fairPriceMinor(base, hype.index(), hype.velocity());
            long fair1m = fairPrice.fairPriceMinor(base, calculator.indexAt(history, window, 1),
                    calculator.velocityAt(history, 1));
            long fair15m = fairPrice.fairPriceMinor(base, calculator.indexAt(history, window, 15),
                    calculator.velocityAt(history, 15));
            long fairBase = fairPrice.fairPriceMinor(base, 0.0, 1.0);
            Quote updated = new Quote(
                    q.ticker(), q.lastPriceMinor(), q.change1mPct(), q.change15mPct(),
                    q.change24hPct(), q.volume15m(), q.asOf(),
                    fairNow,
                    FairPriceCalculator.changePct(fairNow, fair1m),
                    FairPriceCalculator.changePct(fairNow, fair15m),
                    FairPriceCalculator.changePct(fairNow, fairBase),
                    q.hasTrades(),
                    q.initialPriceMinor());
            prices.put(ticker, new Price(updated, current.change5m(), current.change1h(),
                    current.sequence(), current.listedAtMs()));
        }
    }

    /**
     * Starts each account at its registered balance and applies the cash and share changes from trade
     * aggregates.
     */
    private static Map<UUID, Portfolio> readPortfolios(List<JsonNode> balances) {
        Map<UUID, Portfolio> accounts = new HashMap<>();
        for (var row : balances) {
            UUID id = UUID.fromString(row.get("playerId").asString());
            var account = accounts.computeIfAbsent(id, key -> new Portfolio(key,
                    row.get("displayName").asString(), row.get("initialBalanceMinor").asLong(), new HashMap<>()));
            long shares = row.get("shares").asLong();
            if (shares != 0) {
                account.positions().put(row.get("ticker").asString(), shares);
            }
            accounts.put(id, new Portfolio(id, account.displayName(),
                    Math.addExact(account.cashMinor(), row.get("delta").asLong()), account.positions()));
        }
        return accounts;
    }

    /** Values positions at the latest price and uses player ID to break ties. */
    private static List<Entry> rankPortfolios(Map<UUID, Portfolio> accounts, Map<String, Price> prices) {
        List<Entry> entries = new ArrayList<>();
        for (var account : accounts.values()) {
            long value = 0;
            for (var position : account.positions().entrySet()) {
                var price = prices.get(position.getKey());
                if (price == null) {
                    throw new IllegalStateException("Price snapshot incomplete");
                }
                value = Math.addExact(value, Math.multiplyExact(position.getValue(), price.quote().lastPriceMinor()));
            }
            entries.add(new Entry(0, account.playerId(), account.displayName(),
                    Math.addExact(account.cashMinor(), value), account.cashMinor(), value));
        }
        entries.sort(Comparator.comparingLong(Entry::portfolioValueMinor).reversed().thenComparing(Entry::playerId));
        for (int i = 0; i < entries.size(); i++) {
            var entry = entries.get(i);
            entries.set(i, new Entry(i + 1, entry.playerId(), entry.displayName(),
                    entry.portfolioValueMinor(), entry.cashMinor(), entry.positionsValueMinor()));
        }
        return entries;
    }

    /** Returns a zero-filled minute history for tickers without reactions. */
    public HypeCalculator.History history(String ticker) {
        var current = histories.get(ticker);
        return current != null ? current : HypeCalculator.History.empty(asOf.toEpochMilli() / 60_000);
    }
}
