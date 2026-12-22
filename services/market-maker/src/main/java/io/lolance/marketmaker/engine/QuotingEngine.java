package io.lolance.marketmaker.engine;

import io.lolance.marketmaker.config.MarketMakerProperties;
import io.lolance.marketmaker.exchange.ExchangeApiException;
import io.lolance.marketmaker.exchange.ExchangeClient;
import io.lolance.marketmaker.exchange.model.Instrument;
import io.lolance.marketmaker.exchange.model.Order;
import io.lolance.marketmaker.exchange.model.PlaceOrderRequest;
import io.lolance.marketmaker.exchange.model.Portfolio;
import io.lolance.marketmaker.exchange.model.Side;
import io.lolance.marketmaker.http.Deadline;
import io.lolance.marketmaker.marketdata.MarketDataClient;
import io.lolance.marketmaker.metrics.MarketMakerMetrics;
import io.lolance.marketmaker.strategy.QuotingStrategy;
import io.lolance.marketmaker.strategy.QuotingStrategy.QuoteLevel;
import io.lolance.marketmaker.strategy.QuotingStrategy.QuotePlan;
import io.lolance.marketmaker.time.TimeSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;

/**
 * One quoting cycle: read the exchange state, compute fair prices, reconcile the resting book and
 * place the plan.
 *
 * <p>Every exchange call is bounded by a single {@link Deadline} per cycle, so a slow exchange can
 * never stretch a cycle past {@code mm.cycle-budget-ms}. Rate limiting is handled twice: the client
 * paces requests and turns a {@code 429} into a deferred cycle, and per-ticker failures back off
 * exponentially so a permanent {@code 422} does not churn the book every refresh.
 */
@Service
public class QuotingEngine {

    private static final Logger log = LoggerFactory.getLogger(QuotingEngine.class);
    private static final long NANOS_PER_SECOND = 1_000_000_000L;

    private final ExchangeClient exchange;
    private final MarketDataClient marketData;
    private final QuotingStrategy strategy;
    private final MarketMakerMetrics metrics;
    private final TimeSource time;
    private final Duration cycleBudget;
    private final long maxPositionPerTicker;
    private final long failureBackoffMaxNanos;

    private final Map<String, TickerState> states = new ConcurrentHashMap<>();
    private final Map<String, Long> positions = new ConcurrentHashMap<>();
    private final Map<String, Long> sellablePositions = new ConcurrentHashMap<>();
    private final Map<String, ReentrantLock> tickerLocks = new ConcurrentHashMap<>();
    private final ReentrantLock cycleLock = new ReentrantLock();
    private final AtomicInteger rotation = new AtomicInteger();
    private final Instant startedAt;
    private volatile boolean inventoryLoaded;

    public QuotingEngine(ExchangeClient exchange,
                         MarketDataClient marketData,
                         QuotingStrategy strategy,
                         MarketMakerMetrics metrics,
                         MarketMakerProperties properties,
                         TimeSource time) {
        this.exchange = exchange;
        this.marketData = marketData;
        this.strategy = strategy;
        this.metrics = metrics;
        this.time = time;
        this.cycleBudget = Duration.ofMillis(properties.cycleBudgetMs());
        this.maxPositionPerTicker = properties.maxPositionPerTicker();
        this.failureBackoffMaxNanos = properties.failureBackoffMaxSeconds() * NANOS_PER_SECOND;
        this.startedAt = time.now();
    }

    @Scheduled(fixedDelayString = "${mm.refresh-ms:5000}", initialDelayString = "${mm.initial-delay-ms:1000}")
    void scheduledTick() {
        runCycle();
    }

    /**
     * Runs one cycle. Never throws: a failing cycle is logged with its stack trace and counted, so
     * the scheduler keeps running and the failure is visible in the metrics.
     */
    public void runCycle() {
        if (!cycleLock.tryLock()) {
            log.warn("reason=cycle_overlap action=skipped");
            return;
        }
        String result = "ok";
        try {
            doRunCycle(Deadline.after(cycleBudget, time));
        } catch (Deadline.Exceeded e) {
            result = "budget_exhausted";
            log.warn("reason=cycle_budget_exhausted operation={} left_ms={}", e.operation(), e.remaining().toMillis());
        } catch (ExchangeApiException.RateLimited e) {
            result = "rate_limited";
            log.warn("reason=cycle_rate_limited retry_after_s={} deferred=next_cycle", e.retryAfterSeconds());
        } catch (ExchangeApiException.Unauthorized e) {
            result = "unauthorized";
            log.warn("reason=unauthorized hint=check_MM_API_KEY code={}", e.code());
        } catch (RuntimeException e) {
            result = "failed";
            log.error("reason=cycle_failed action=investigate", e);
        } finally {
            cycleLock.unlock();
            metrics.cycleFinished(result);
        }
    }

    private void doRunCycle(Deadline deadline) {
        List<Instrument> instruments = exchange.listInstruments(deadline);
        Map<String, Instrument> byTicker = new HashMap<>();
        for (Instrument instrument : instruments) {
            if (instrument != null && instrument.ticker() != null && !instrument.ticker().isBlank()) {
                byTicker.put(instrument.ticker(), instrument);
            }
        }
        List<String> tickers = byTicker.values().stream()
                .filter(Instrument::isTrading)
                .filter(instrument -> instrument.basePriceMinor() > 0)
                .map(Instrument::ticker)
                .sorted()
                .toList();

        Map<String, List<Order>> openByTicker = new HashMap<>();
        for (Order order : exchange.listOpenOrders(deadline)) {
            if (order != null && order.ticker() != null) {
                openByTicker.computeIfAbsent(order.ticker(), key -> new ArrayList<>()).add(order);
            }
        }

        boolean inventoryReady = updateInventory(tickers, deadline);
        stopInactiveTickers(byTicker, openByTicker, deadline);
        if (!inventoryReady) {
            return;
        }

        // Leave most of the cycle for placing and cancelling orders.
        var hypeDeadline = Deadline.after(deadline.remaining().dividedBy(3), time);
        Map<String, MarketDataClient.HypeSignal> hypeByTicker = marketData.fetchHype(tickers, hypeDeadline);
        if (!tickers.isEmpty() && hypeByTicker.isEmpty()) {
            log.warn("reason=hype_unavailable tickers={} fallback_hype=0", tickers.size());
        }

        // Rotate first so quiet tickers never starve, then prioritize tickers with active hype so
        // hype spikes are repriced immediately instead of waiting behind hundreds of idle memes.
        int size = tickers.size();
        int start = size == 0 ? 0 : Math.floorMod(rotation.getAndIncrement(), size);
        List<String> ordered = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            ordered.add(tickers.get((start + i) % size));
        }
        ordered.sort((a, b) -> Double.compare(
                hypeByTicker.getOrDefault(b, MarketDataClient.HypeSignal.ZERO).index(),
                hypeByTicker.getOrDefault(a, MarketDataClient.HypeSignal.ZERO).index()));
        for (String ticker : ordered) {
            quoteTicker(ticker, byTicker.get(ticker),
                    hypeByTicker.getOrDefault(ticker, MarketDataClient.HypeSignal.ZERO),
                    openByTicker.getOrDefault(ticker, List.of()),
                    deadline);
        }
    }

    private void stopInactiveTickers(Map<String, Instrument> byTicker,
                                     Map<String, List<Order>> openByTicker,
                                     Deadline deadline) {
        Set<String> managed = new TreeSet<>(states.keySet());
        managed.addAll(openByTicker.keySet());
        for (String ticker : managed) {
            Instrument instrument = byTicker.get(ticker);
            if (instrument == null || !instrument.isTrading() || instrument.basePriceMinor() <= 0) {
                stopQuoting(ticker, openByTicker.getOrDefault(ticker, List.of()), instrument, deadline);
            }
        }
    }

    private void quoteTicker(String ticker,
                             Instrument instrument,
                             MarketDataClient.HypeSignal hypeSignal,
                             List<Order> openOrders,
                             Deadline deadline) {
        TickerState state = states.get(ticker);
        if (state != null && state.retryAfterNanos() > time.nanoTime()) {
            log.debug("ticker={} reason=quote_backoff failures={}", ticker, state.failures());
            return;
        }
        ReentrantLock lock = lockFor(ticker);
        if (!lock.tryLock()) {
            log.debug("ticker={} reason=lock_busy", ticker);
            return;
        }
        try {
            long position = positions.getOrDefault(ticker, 0L);
            long sellable = sellablePositions.getOrDefault(ticker, 0L);
            QuotePlan plan = strategy.plan(ticker, instrument.basePriceMinor(),
                    hypeSignal.index(), hypeSignal.velocity(), position, sellable,
                    maxPositionPerTicker);
            if (plan.isEmpty()) {
                log.warn("ticker={} reason=no_quotable_levels fair={} position={}", ticker, plan.fairPriceMinor(), position);
                List<String> clearedIds = new ArrayList<>();
                CancelResult cleared = cancelQuotes(openOrders, deadline, Set.of(), clearedIds);
                if (cleared.failure() != null) {
                    recordQuotingFailure(ticker, state, plan.fairPriceMinor(), clearedIds, cleared.failure());
                } else {
                    states.remove(ticker);
                    metrics.clearFairPrice(ticker);
                }
                return;
            }
            metrics.setFairPrice(ticker, plan.fairPriceMinor());

            if (foreignQuotesDetected(openOrders, state)) {
                metrics.foreignQuotesDetected();
                log.error("ticker={} reason=foreign_quotes_detected hint=another_instance_active skipped=this_cycle",
                        ticker);
                return;
            }

            if (restingLevelsMatch(plan, openOrders)) {
                boolean adopted = state == null;
                states.put(ticker, new TickerState(plan.fairPriceMinor(), idsOf(openOrders), 0, 0L));
                if (adopted) {
                    log.info("ticker={} reason=existing_quotes_adopted orders={} fair={}",
                            ticker, openOrders.size(), plan.fairPriceMinor());
                }
                return;
            }

            String reason = repriceReason(state, plan);
            Set<String> knownOrderIds = state == null ? Set.of() : Set.copyOf(state.placedOrderIds());
            List<String> trackedOrderIds = new ArrayList<>();
            AtomicReference<PendingLevel> inFlight = new AtomicReference<>();
            CancelResult cancelResult = cancelQuotes(openOrders, deadline, knownOrderIds, trackedOrderIds);
            int cancelled = cancelResult.cancelled();
            if (cancelResult.failure() != null) {
                // The old quotes are still live; placing a replacement plan would duplicate them.
                recordQuotingFailure(ticker, state, plan.fairPriceMinor(), trackedOrderIds, cancelResult.failure());
                return;
            }
            PlaceResult placed;
            try {
                placed = place(ticker, plan, deadline, trackedOrderIds, inFlight);
            } catch (RuntimeException e) {
                if (!trackedOrderIds.isEmpty() || inFlight.get() != null) {
                    // Record orders already placed/kept plus any single POST whose response timed out
                    // after sending, so the next cycle does not treat our own resting quote as foreign.
                    states.put(ticker, new TickerState(plan.fairPriceMinor(), List.copyOf(trackedOrderIds),
                            failuresOf(state), 0L, inFlight.get()));
                }
                throw e;
            }
            states.put(ticker, new TickerState(plan.fairPriceMinor(), placed.orderIds(),
                    placed.failure() == null ? 0 : failuresOf(state), 0L, inFlight.get()));

            log.info("ticker={} reason={} fair={} position={} cancelled={} placed={} failed={}",
                    ticker, reason, plan.fairPriceMinor(), position, cancelled,
                    placed.orderIds().size(), placed.failure() == null ? "none" : placed.failure().code());

            if (placed.failure() instanceof ExchangeApiException.RateLimited limited) {
                throw limited;
            }
            if (placed.failure() instanceof ExchangeApiException.Unauthorized unauthorized) {
                throw unauthorized;
            }
            if (placed.failure() != null) {
                onQuotingFailure(ticker, placed.failure());
            }
        } catch (ExchangeApiException.RateLimited e) {
            throw e;
        } catch (ExchangeApiException.Unauthorized e) {
            throw e;
        } catch (ExchangeApiException e) {
            onQuotingFailure(ticker, e);
        } finally {
            lock.unlock();
        }
    }

    private String repriceReason(TickerState state, QuotePlan plan) {
        if (state == null) {
            return "initial";
        }
        return strategy.needsReprice(plan.fairPriceMinor(), state.quotedFairMinor()) ? "fair_moved" : "levels_out_of_sync";
    }

    /**
     * A resting level is in sync only when it is unfilled and its quantity matches the plan
     * exactly, so a partial fill is topped up and a changed {@code mm.level-size} is applied.
     */
    private boolean restingLevelsMatch(QuotePlan plan, List<Order> openOrders) {
        if (openOrders.size() != plan.totalLevels()) {
            return false;
        }
        Set<String> planned = new HashSet<>();
        for (QuoteLevel level : plan.bids()) {
            planned.add(Side.BUY.name() + ":" + level.priceMinor() + ":" + level.quantity());
        }
        for (QuoteLevel level : plan.asks()) {
            planned.add(Side.SELL.name() + ":" + level.priceMinor() + ":" + level.quantity());
        }
        for (Order order : openOrders) {
            if (order.side() == null || !order.isOpen() || order.filled() != 0) {
                return false;
            }
            long quantity = order.quantity() == null ? 0L : order.quantity();
            if (!planned.remove(order.side().name() + ":" + order.priceOrZero() + ":" + quantity)) {
                return false;
            }
        }
        return planned.isEmpty();
    }

    private CancelResult cancelQuotes(List<Order> openOrders, Deadline deadline) {
        return cancelQuotes(openOrders, deadline, Set.of(), new ArrayList<>());
    }

    private CancelResult cancelQuotes(List<Order> openOrders, Deadline deadline,
                                      Set<String> knownOrderIds, List<String> survivingIds) {
        int cancelled = 0;
        ExchangeApiException failure = null;
        for (Order order : openOrders) {
            if (order.orderId() == null || order.orderId().isBlank()) {
                continue;
            }
            try {
                exchange.cancelOrder(order.orderId(), deadline);
                cancelled++;
            } catch (ExchangeApiException.RateLimited e) {
                throw e;
            } catch (ExchangeApiException.Unauthorized e) {
                throw e;
            } catch (ExchangeApiException.NotFound | ExchangeApiException.Conflict e) {
                log.info("ticker={} order={} reason=order_already_gone code={}", order.ticker(), order.orderId(), e.code());
            } catch (ExchangeApiException e) {
                // Track every survivor (known or not): a cancelled quote must not be forgotten just
                // because the process restarted without state, and placement waits until all are gone.
                survivingIds.add(order.orderId());
                log.warn("ticker={} order={} reason=cancel_failed code={}", order.ticker(), order.orderId(), e.code());
                if (failure == null) {
                    failure = e;
                }
            }
        }
        return new CancelResult(cancelled, failure);
    }

    /** Places every level of the plan, stopping at the first failure, and reports what was placed. */
    private PlaceResult place(String ticker, QuotePlan plan, Deadline deadline,
                              List<String> orderIds, AtomicReference<PendingLevel> inFlight) {
        ExchangeApiException failure = placeSide(ticker, Side.BUY, plan.bids(), deadline, orderIds, inFlight);
        if (failure == null) {
            failure = placeSide(ticker, Side.SELL, plan.asks(), deadline, orderIds, inFlight);
        }
        return new PlaceResult(List.copyOf(orderIds), failure);
    }

    private ExchangeApiException placeSide(String ticker, Side side, List<QuoteLevel> levels, Deadline deadline,
                                           List<String> orderIds, AtomicReference<PendingLevel> inFlight) {
        for (QuoteLevel level : levels) {
            PendingLevel attempt = new PendingLevel(side, level.priceMinor(), level.quantity(), time.now());
            inFlight.set(attempt);
            try {
                Order order = exchange.placeOrder(
                        PlaceOrderRequest.limit(ticker, side, level.quantity(), level.priceMinor()),
                        UUID.randomUUID().toString(),
                        deadline);
                inFlight.set(null);
                metrics.orderPlaced(side, "success");
                if (order != null && order.orderId() != null && !order.orderId().isBlank()) {
                    orderIds.add(order.orderId());
                }
            } catch (ExchangeApiException e) {
                if (!(e instanceof ExchangeApiException.Unavailable)) {
                    inFlight.set(null);
                }
                metrics.orderPlaced(side, "error");
                return e;
            }
        }
        return null;
    }

    private void onQuotingFailure(String ticker, ExchangeApiException e) {
        TickerState previous = states.get(ticker);
        recordQuotingFailure(ticker, previous,
                previous == null ? 0L : previous.quotedFairMinor(),
                previous == null ? List.of() : previous.placedOrderIds(), e);
    }

    private void recordQuotingFailure(String ticker, TickerState previous, long quotedFairMinor,
                                      List<String> placedOrderIds, ExchangeApiException e) {
        int failures = failuresOf(previous) + 1;
        long backoffSeconds = Math.min(1L << Math.min(failures - 1, 16), failureBackoffMaxNanos / NANOS_PER_SECOND);
        long retryAfterNanos = time.nanoTime() + backoffSeconds * NANOS_PER_SECOND;
        states.put(ticker, new TickerState(
                quotedFairMinor,
                List.copyOf(placedOrderIds),
                failures,
                retryAfterNanos,
                previous == null ? null : previous.unconfirmed()));
        metrics.quoteFailed(e.code());
        log.warn("ticker={} reason=quote_failed code={} failures={} backoff_s={}", ticker, e.code(), failures, backoffSeconds);
    }

    /**
     * Positions come from {@code /api/portfolio}, the only authoritative source. When it is
     * unavailable after a previous successful load the previous values are kept rather than replaced
     * by an approximation from the order history, which would be off by orders of magnitude. On a
     * cold start there are no previous values, so quoting waits until the first portfolio snapshot
     * arrives instead of fabricating zero inventory.
     *
     * <p>All open orders of a ticker are cancelled before a new plan is placed (and placement is
     * skipped if any cancel fails), so reserved shares will be released before replacement; until
     * then the free plus reserved quantity is the inventory that can back the plan's ask side.</p>
     *
     * @return {@code true} when inventory values are ready for quoting
     */
    private boolean updateInventory(List<String> tickers, Deadline deadline) {
        Portfolio portfolio;
        try {
            portfolio = exchange.getPortfolio(deadline);
        } catch (ExchangeApiException.RateLimited e) {
            throw e;
        } catch (ExchangeApiException.Unauthorized e) {
            throw e;
        } catch (ExchangeApiException e) {
            metrics.inventoryUnavailable();
            log.warn("reason=inventory_unavailable code={} kept=previous loaded={}", e.code(), inventoryLoaded);
            return inventoryLoaded;
        }
        Map<String, Long> quantities = portfolio.quantitiesByTicker();
        Map<String, Long> available = portfolio.availableQuantitiesByTicker();
        Map<String, Long> reserved = portfolio.reservedQuantitiesByTicker();
        Set<String> known = new TreeSet<>(tickers);
        known.addAll(quantities.keySet());
        known.addAll(states.keySet());
        for (String ticker : known) {
            long quantity = quantities.getOrDefault(ticker, 0L);
            long availableQuantity = Math.max(0L, available.getOrDefault(ticker, 0L));
            long reservedQuantity = Math.max(0L, reserved.getOrDefault(ticker, 0L));
            long backedQuantity = availableQuantity > Long.MAX_VALUE - reservedQuantity
                    ? Long.MAX_VALUE : availableQuantity + reservedQuantity;
            long sellable = Math.min(Math.max(0L, quantity), backedQuantity);
            positions.put(ticker, quantity);
            sellablePositions.put(ticker, sellable);
            metrics.setInventory(ticker, quantity);
        }
        inventoryLoaded = true;
        return true;
    }

    private void stopQuoting(String ticker, List<Order> openOrders, Instrument instrument, Deadline deadline) {
        ReentrantLock lock = lockFor(ticker);
        if (!lock.tryLock()) {
            log.debug("ticker={} reason=lock_busy", ticker);
            return;
        }
        try {
            CancelResult cancelResult = cancelQuotes(openOrders, deadline);
            if (cancelResult.failure() != null) {
                log.warn("ticker={} reason=stop_quoting_failed code={}", ticker, cancelResult.failure().code());
                return;
            }
            int cancelled = cancelResult.cancelled();
            states.remove(ticker);
            metrics.clearFairPrice(ticker);
            if (instrument == null) {
                log.info("ticker={} reason=instrument_removed cancelled={}", ticker, cancelled);
            } else if (instrument.basePriceMinor() <= 0) {
                log.info("ticker={} status={} reason=no_quotable_base_price cancelled={}",
                        ticker, instrument.status(), cancelled);
            } else {
                log.info("ticker={} status={} reason=instrument_not_trading cancelled={}",
                        ticker, instrument.status(), cancelled);
            }
        } finally {
            lock.unlock();
        }
    }

    /**
     * Detects open orders for a ticker that this process did not place after it started: the only
     * realistic cause is a second instance quoting with the same API key, which would make the two
     * replicas cancel and replace each other's orders forever. Better to stop quoting the ticker
     * than to fight over it.
     */
    private boolean foreignQuotesDetected(List<Order> openOrders, TickerState state) {
        if (state == null || (state.placedOrderIds().isEmpty() && state.unconfirmed() == null)) {
            return false;
        }
        Set<String> known = Set.copyOf(state.placedOrderIds());
        PendingLevel pending = state.unconfirmed();
        for (Order order : openOrders) {
            if (order.orderId() == null || known.contains(order.orderId())) {
                continue;
            }
            Instant createdAt = parseInstant(order.createdAt());
            if (createdAt != null && createdAt.isAfter(startedAt)) {
                if (pending != null && matchesPending(order, createdAt, pending)) {
                    // Consume at most one matching order from our own uncertain in-flight POST.
                    pending = null;
                    continue;
                }
                return true;
            }
        }
        return false;
    }

    private static boolean matchesPending(Order order, Instant createdAt, PendingLevel pending) {
        long quantity = order.quantity() == null ? 0L : order.quantity();
        return order.side() == pending.side()
                && order.priceOrZero() == pending.priceMinor()
                && quantity == pending.quantity()
                && !createdAt.isBefore(pending.attemptedAt().minusSeconds(1))
                && !createdAt.isAfter(pending.attemptedAt().plusSeconds(10));
    }

    private static Instant parseInstant(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Instant.parse(value);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static List<String> idsOf(List<Order> orders) {
        return orders.stream()
                .map(Order::orderId)
                .filter(id -> id != null && !id.isBlank())
                .toList();
    }

    private static int failuresOf(TickerState state) {
        return state == null ? 0 : state.failures();
    }

    private ReentrantLock lockFor(String ticker) {
        return tickerLocks.computeIfAbsent(ticker, key -> new ReentrantLock());
    }

    /** What was last quoted for a ticker, plus the retry bookkeeping of a failing ticker. */
    private record PendingLevel(Side side, long priceMinor, long quantity, Instant attemptedAt) {
    }

    private record TickerState(long quotedFairMinor, List<String> placedOrderIds, int failures,
                               long retryAfterNanos, PendingLevel unconfirmed) {
        TickerState(long quotedFairMinor, List<String> placedOrderIds, int failures, long retryAfterNanos) {
            this(quotedFairMinor, placedOrderIds, failures, retryAfterNanos, null);
        }
    }

    private record CancelResult(int cancelled, ExchangeApiException failure) {
    }

    private record PlaceResult(List<String> orderIds, ExchangeApiException failure) {
    }
}
