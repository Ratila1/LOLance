package io.lolance.marketmaker.metrics;

import io.lolance.marketmaker.exchange.model.Side;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Market-maker metrics (spec §7.10 / §7.9 naming style):
 *
 * <ul>
 *   <li>{@code mm_orders_placed_total{side,result}} — counter;</li>
 *   <li>{@code mm_fair_price{ticker}} — gauge, last computed fair price;</li>
 *   <li>{@code mm_inventory{ticker}} — gauge, shares held per ticker, taken from
 *       {@code /api/portfolio} (the authoritative position, not a net-filled approximation);</li>
 *   <li>{@code mm_cycle_finished_total{result}} — counter, outcome of one quoting cycle;</li>
 *   <li>{@code mm_quote_failures_total{code}} — counter, quoting failures by exchange error code;</li>
 *   <li>{@code mm_inventory_unavailable_total} — counter, portfolio reads that failed
 *       (the inventory gauges then keep their previous values);</li>
 *   <li>{@code mm_foreign_quotes_total} — counter, open orders that the bot did not place in this
 *       process, i.e. a strong hint that a second instance is quoting with the same API key.</li>
 * </ul>
 *
 * <p>Micrometer publishes dotted names as underscores, so the meters below are exported exactly as
 * {@code mm_orders_placed_total}, {@code mm_fair_price}, {@code mm_inventory},
 * {@code mm_cycle_finished_total}, {@code mm_quote_failures_total},
 * {@code mm_inventory_unavailable_total} and {@code mm_foreign_quotes_total} by the Prometheus
 * registry (the counter suffix is added by Micrometer).
 */
@Component
public class MarketMakerMetrics {

    static final String ORDERS_PLACED = "mm.orders.placed";
    static final String FAIR_PRICE = "mm.fair.price";
    static final String INVENTORY = "mm.inventory";
    static final String CYCLE_FINISHED = "mm.cycle.finished";
    static final String QUOTE_FAILURES = "mm.quote.failures";
    static final String INVENTORY_UNAVAILABLE = "mm.inventory.unavailable";
    static final String FOREIGN_QUOTES = "mm.foreign.quotes";

    private static final String[] ORDER_RESULTS = {"success", "error"};
    private static final String[] CYCLE_RESULTS = {"ok", "rate_limited", "budget_exhausted", "failed"};

    private final MeterRegistry registry;
    private final Map<String, AtomicReference<Double>> fairPrices = new ConcurrentHashMap<>();
    private final Map<String, AtomicLong> inventories = new ConcurrentHashMap<>();

    public MarketMakerMetrics(MeterRegistry registry) {
        this.registry = registry;
        // Pre-register the counters with zero values so the series is exported from startup and
        // dashboards/alerts do not have to wait for the first order.
        for (Side side : Side.values()) {
            for (String result : ORDER_RESULTS) {
                register(ORDERS_PLACED, "Orders placed by the market maker", "side", side.name(), "result", result);
            }
        }
        for (String result : CYCLE_RESULTS) {
            register(CYCLE_FINISHED, "Quoting cycles by outcome", "result", result);
        }
        register(INVENTORY_UNAVAILABLE, "Portfolio reads that failed; inventory gauges keep their previous values");
        register(FOREIGN_QUOTES, "Open orders not placed by this instance (another replica is likely active)");
    }

    private void register(String name, String description, String... tags) {
        Counter.builder(name).description(description).tags(tags).register(registry);
    }

    /** {@code result} is a fixed low-cardinality set: {@code success} or {@code error}. */
    public void orderPlaced(Side side, String result) {
        Counter.builder(ORDERS_PLACED)
                .description("Orders placed by the market maker")
                .tags("side", side.name(), "result", result)
                .register(registry)
                .increment();
    }

    /**
     * {@code result} is one of {@code ok}, {@code rate_limited}, {@code budget_exhausted},
     * {@code failed}.
     */
    public void cycleFinished(String result) {
        Counter.builder(CYCLE_FINISHED)
                .description("Quoting cycles by outcome")
                .tag("result", result)
                .register(registry)
                .increment();
    }

    /** {@code code} is the exchange error code (or a transport code) that stopped a reprice. */
    public void quoteFailed(String code) {
        Counter.builder(QUOTE_FAILURES)
                .description("Quoting failures by exchange error code")
                .tag("code", code)
                .register(registry)
                .increment();
    }

    public void inventoryUnavailable() {
        Counter.builder(INVENTORY_UNAVAILABLE)
                .description("Portfolio reads that failed; inventory gauges keep their previous values")
                .register(registry)
                .increment();
    }

    public void foreignQuotesDetected() {
        Counter.builder(FOREIGN_QUOTES)
                .description("Open orders not placed by this instance (another replica is likely active)")
                .register(registry)
                .increment();
    }

    public void setFairPrice(String ticker, long fairPriceMinor) {
        AtomicReference<Double> holder = fairPrices.computeIfAbsent(ticker, key -> {
            AtomicReference<Double> created = new AtomicReference<>(0.0);
            Gauge.builder(FAIR_PRICE, created, AtomicReference::get)
                    .description("Last fair price computed by the market maker")
                    .tag("ticker", key)
                    .register(registry);
            return created;
        });
        holder.set((double) fairPriceMinor);
    }

    /** Removes the fair-price series of a ticker whose quoting stopped; its position gauge stays. */
    public void clearFairPrice(String ticker) {
        fairPrices.remove(ticker);
        registry.find(FAIR_PRICE).tag("ticker", ticker).gauges().forEach(registry::remove);
    }

    public void setInventory(String ticker, long quantity) {
        inventories.computeIfAbsent(ticker, key -> {
            AtomicLong created = new AtomicLong(0L);
            Gauge.builder(INVENTORY, created, AtomicLong::get)
                    .description("Shares held per ticker, from the exchange portfolio")
                    .tag("ticker", key)
                    .register(registry);
            return created;
        }).set(quantity);
    }
}
