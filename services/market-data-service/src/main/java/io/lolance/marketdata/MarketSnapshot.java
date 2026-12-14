package io.lolance.marketdata;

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

record MarketSnapshot(Instant asOf, Map<String, Price> prices, Map<String, HypeCalculator.History> histories,
                      Map<UUID, Portfolio> accounts, List<Entry> leaderboard, Set<String> delisted) {
    record Quote(String ticker, long lastPriceMinor, double change1mPct, double change15mPct,
                 long volume15m, Instant asOf) {}
    record Price(Quote quote, double change5m, double change1h, long sequence) {
        double change(String window) {
            return switch (window) {
                case "1m" -> quote.change1mPct();
                case "5m" -> change5m;
                case "15m" -> quote.change15mPct();
                case "1h" -> change1h;
                default -> throw new IllegalArgumentException("Invalid window");
            };
        }
    }
    record Portfolio(UUID playerId, String displayName, long cashMinor, Map<String, Long> positions) {}
    record Entry(int rank, UUID playerId, String displayName, long portfolioValueMinor,
                 long cashMinor, long positionsValueMinor) {}

    private static double change(long price, long reference, long fallback) {
        long base = reference > 0 ? reference : fallback;
        return base == 0 ? 0 : (price - base) * 100.0 / base;
    }

    static MarketSnapshot build(Instant now, List<JsonNode> instruments, List<JsonNode> trades,
                                Map<String, HypeCalculator.History> histories, List<JsonNode> balances) {
        Map<String, Price> prices = new TreeMap<>();
        Set<String> removed = new HashSet<>();
        for (var item : instruments) {
            String ticker = item.get("ticker").asString();
            if (item.get("active").asInt() == 0) {
                removed.add(ticker);
            } else {
                var quote = new Quote(ticker, item.get("initialPriceMinor").asLong(), 0, 0, 0,
                        Instant.ofEpochMilli(item.get("timeMs").asLong()));
                prices.put(ticker, new Price(quote, 0, 0, -1));
            }
        }
        for (var row : trades) {
            String ticker = row.get("ticker").asString();
            long price = row.get("price").asLong();
            long initial = prices.containsKey(ticker)
                    ? prices.get(ticker).quote().lastPriceMinor() : row.get("firstPrice").asLong();
            var quote = new Quote(ticker, price, change(price, row.get("p1").asLong(), initial),
                    change(price, row.get("p15").asLong(), initial), row.get("volume").asLong(),
                    Instant.ofEpochMilli(row.get("lastMs").asLong()));
            prices.put(ticker, new Price(quote, change(price, row.get("p5").asLong(), initial),
                    change(price, row.get("p60").asLong(), initial), row.get("seq").asLong()));
        }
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
        removed.forEach(prices::remove);
        return new MarketSnapshot(now, Map.copyOf(prices), histories, Map.copyOf(accounts),
                List.copyOf(entries), Set.copyOf(removed));
    }

    HypeCalculator.History history(String ticker) {
        var current = histories.get(ticker);
        return current != null ? current : HypeCalculator.History.empty(asOf.toEpochMilli() / 60_000);
    }
}
