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
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;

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
    private final Map<String, Long> lastAttemptNanos = new ConcurrentHashMap<>();
    private static final int BATCH_THRESHOLD = 2;
    private static final int FAST_PATH_MIN_TICKERS = 10;
    private static final int BATCH_LIMIT = 100;
    private final Instant startedAt;
    private volatile boolean inventoryLoaded;
    private volatile long cashBalanceMinor;
    private volatile long cashReservedMinor;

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

        if (tickers.size() >= FAST_PATH_MIN_TICKERS) {
            doRunFastCycle(byTicker, tickers, deadline);
            return;
        }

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

        // Keep a 1% global cash safety margin and share the rest across tickers. Each ticker's
        // budget excludes reservations of other tickers via the cycle-local free-cash pool, so a
        // single high-priced meme can never consume everyone else's bid capacity.
        long spendableTotalMinor = Math.max(0L, cashBalanceMinor) / 100L * 90L;
        long perTickerBudgetMinor = tickers.isEmpty() ? 0L : spendableTotalMinor / tickers.size();
        CashPool cashPool = new CashPool(Math.max(0L, cashBalanceMinor - Math.max(0L, cashReservedMinor)));

        // Leave most of the cycle for placing and cancelling orders.
        var hypeDeadline = Deadline.after(deadline.remaining().dividedBy(3), time);
        Map<String, MarketDataClient.HypeSignal> hypeByTicker = marketData.fetchHype(tickers, hypeDeadline);
        if (!tickers.isEmpty() && hypeByTicker.isEmpty()) {
            log.warn("reason=hype_unavailable tickers={} fallback_hype=0", tickers.size());
        }

        // Rotate first so quiet tickers never starve. Then recover incomplete books first (a side
        // with no open quote is not tradable), and within each group prioritize active hype so
        // hype spikes are repriced immediately instead of waiting behind idle memes.
        int size = tickers.size();
        int start = size == 0 ? 0 : Math.floorMod(rotation.getAndIncrement(), size);
        List<String> ordered = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            ordered.add(tickers.get((start + i) % size));
        }
        ordered.sort((a, b) -> {
            int byAge = Long.compare(
                    lastAttemptNanos.getOrDefault(a, Long.MIN_VALUE),
                    lastAttemptNanos.getOrDefault(b, Long.MIN_VALUE));
            if (byAge != 0) {
                return byAge;
            }
            boolean completeA = hasBothQuoteSides(openByTicker.getOrDefault(a, List.of()));
            boolean completeB = hasBothQuoteSides(openByTicker.getOrDefault(b, List.of()));
            if (completeA != completeB) {
                return completeA ? 1 : -1;
            }
            return Double.compare(
                    hypeByTicker.getOrDefault(b, MarketDataClient.HypeSignal.ZERO).index(),
                    hypeByTicker.getOrDefault(a, MarketDataClient.HypeSignal.ZERO).index());
        });
        for (String ticker : ordered) {
            quoteTicker(ticker, byTicker.get(ticker),
                    hypeByTicker.getOrDefault(ticker, MarketDataClient.HypeSignal.ZERO),
                    openByTicker.getOrDefault(ticker, List.of()),
                    deadline, perTickerBudgetMinor, cashPool);
        }
    }

    /**
     * Fast path for a full universe of tickers (300+): one open-orders read, cross-ticker
     * cancel-batch and place-batch calls pushed through virtual threads (bounded by the shared
     * request pacer), and one global bid budget. This turns ~4 HTTP calls per ticker into a few
     * dozen batched calls per cycle and fits a full 312-ticker sweep in the 2s cycle budget.
     */
    private void doRunFastCycle(Map<String, Instrument> byTicker, List<String> tickers, Deadline deadline) {
        List<Order> allOpen = exchange.listAllOpenOrders(deadline);
        Map<String, List<Order>> openByTicker = new HashMap<>();
        for (Order order : allOpen) {
            if (order != null && order.ticker() != null) {
                openByTicker.computeIfAbsent(order.ticker(), key -> new ArrayList<>()).add(order);
            }
        }
        boolean inventoryReady = updateInventory(tickers, deadline);
        stopInactiveTickers(byTicker, openByTicker, deadline);
        if (!inventoryReady) {
            return;
        }

        long spendableTotalMinor = Math.max(0L, cashBalanceMinor) / 100L * 90L;
        long perTickerBudgetMinor = spendableTotalMinor / tickers.size();
        Map<String, MarketDataClient.HypeSignal> hypeByTicker =
                marketData.fetchHype(tickers, Deadline.after(deadline.remaining().dividedBy(3), time));

        int size = tickers.size();
        int start = Math.floorMod(rotation.getAndIncrement(), size);
        List<String> ordered = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            ordered.add(tickers.get((start + i) % size));
        }
        ordered.sort((a, b) -> {
            int byAge = Long.compare(
                    lastAttemptNanos.getOrDefault(a, Long.MIN_VALUE),
                    lastAttemptNanos.getOrDefault(b, Long.MIN_VALUE));
            if (byAge != 0) {
                return byAge;
            }
            boolean completeA = hasBothQuoteSides(openByTicker.getOrDefault(a, List.of()));
            boolean completeB = hasBothQuoteSides(openByTicker.getOrDefault(b, List.of()));
            if (completeA != completeB) {
                return completeA ? 1 : -1;
            }
            return Double.compare(
                    hypeByTicker.getOrDefault(b, MarketDataClient.HypeSignal.ZERO).index(),
                    hypeByTicker.getOrDefault(a, MarketDataClient.HypeSignal.ZERO).index());
        });

        long keptBuyCostMinor = 0L;
        List<FastTicker> dirty = new ArrayList<>();
        for (String ticker : ordered) {
            Instrument instrument = byTicker.get(ticker);
            List<Order> openOrders = openByTicker.getOrDefault(ticker, List.of());
            TickerState state = states.get(ticker);
            if (state != null && state.retryAfterNanos() > time.nanoTime()) {
                keptBuyCostMinor = addClamped(keptBuyCostMinor, openBuyCostMinor(openOrders));
                continue;
            }
            if (foreignQuotesDetected(openOrders, state)) {
                metrics.foreignQuotesDetected();
                log.error("ticker={} reason=foreign_quotes_detected hint=another_instance_active skipped=this_cycle",
                        ticker);
                keptBuyCostMinor = addClamped(keptBuyCostMinor, openBuyCostMinor(openOrders));
                continue;
            }
            long position = positions.getOrDefault(ticker, 0L);
            long sellable = sellablePositions.getOrDefault(ticker, 0L);
            MarketDataClient.HypeSignal hypeSignal =
                    hypeByTicker.getOrDefault(ticker, MarketDataClient.HypeSignal.ZERO);
            QuotePlan plan = strategy.plan(ticker, instrument.basePriceMinor(),
                    hypeSignal.index(), hypeSignal.velocity(), position, sellable,
                    maxPositionPerTicker, perTickerBudgetMinor);
            if (!plan.isEmpty() && restingLevelsMatch(plan, openOrders)) {
                metrics.setFairPrice(ticker, plan.fairPriceMinor());
                states.put(ticker, new TickerState(plan.fairPriceMinor(), idsOf(openOrders), 0, 0L));
                lastAttemptNanos.put(ticker, time.nanoTime());
                keptBuyCostMinor = addClamped(keptBuyCostMinor, openBuyCostMinor(openOrders));
                continue;
            }
            dirty.add(new FastTicker(ticker, instrument, hypeSignal, openOrders,
                    position, plan, repriceReason(state, plan)));
        }

        // Phase 1: cancel all stale orders across dirty tickers in cross-ticker batches.
        List<Order> toCancel = new ArrayList<>();
        for (FastTicker item : dirty) {
            for (Order order : item.openOrders()) {
                if (order.orderId() != null && !order.orderId().isBlank()) {
                    toCancel.add(order);
                }
            }
        }
        Map<String, ExchangeClient.BatchCancelOutcome> cancelOutcomes = new HashMap<>();
        if (!toCancel.isEmpty()) {
            List<List<Order>> chunks = partition(toCancel, BATCH_LIMIT);
            List<List<ExchangeClient.BatchCancelOutcome>> results = parallelMap(chunks,
                    chunk -> exchange.cancelOrdersBatch(
                            chunk.stream().map(Order::orderId).toList(), deadline));
            for (List<ExchangeClient.BatchCancelOutcome> rows : results) {
                for (ExchangeClient.BatchCancelOutcome row : rows) {
                    if (row.orderId() != null) {
                        cancelOutcomes.put(row.orderId().toString(), row);
                    }
                }
            }
        }

        // Phase 2: account for kept/failed orders, then plan every dirty ticker against the
        // remaining global bid budget and place all replacement orders in cross-ticker batches.
        Map<String, List<Order>> pendingOrders = new HashMap<>();
        for (FastTicker item : dirty) {
            int cancelled = 0;
            ExchangeApiException failure = null;
            List<String> survivingIds = new ArrayList<>();
            for (Order order : item.openOrders()) {
                if (order.orderId() == null || order.orderId().isBlank()) {
                    continue;
                }
                ExchangeClient.BatchCancelOutcome outcome = cancelOutcomes.get(order.orderId());
                if (outcome != null && outcome.success()) {
                    cancelled++;
                } else if (outcome != null && isAlreadyGone(outcome.errorCode())) {
                    log.info("ticker={} order={} reason=order_already_gone code={}",
                            item.ticker(), order.orderId(), outcome.errorCode());
                } else {
                    survivingIds.add(order.orderId());
                    ExchangeApiException mapped = outcome == null
                            ? ExchangeApiException.Unavailable.protocol("MISSING_BATCH_RESULT",
                            "cancel batch omitted order")
                            : batchException(outcome.errorCode(), outcome.errorMessage());
                    if (failure == null) {
                        failure = mapped;
                    }
                }
            }
            if (failure != null) {
                keptBuyCostMinor = addClamped(keptBuyCostMinor, openBuyCostMinor(item.openOrders()));
                recordQuotingFailure(item.ticker(), states.get(item.ticker()), item.plan().fairPriceMinor(),
                        survivingIds, failure);
                continue;
            }
            pendingOrders.put(item.ticker(), item.openOrders());
        }

        long remainingBudgetMinor = Math.max(0L, spendableTotalMinor - keptBuyCostMinor);
        List<FastTicker> toPlace = new ArrayList<>();
        List<ExchangeClient.BatchOrderCommand> commands = new ArrayList<>();
        List<FastOrderRef> refs = new ArrayList<>();
        List<FastTicker> emptyPlans = new ArrayList<>();
        for (FastTicker item : dirty) {
            if (!pendingOrders.containsKey(item.ticker())) {
                continue;
            }
            long position = positions.getOrDefault(item.ticker(), 0L);
            long sellable = sellablePositions.getOrDefault(item.ticker(), 0L);
            QuotePlan plan = strategy.plan(item.ticker(), item.instrument().basePriceMinor(),
                    item.hype().index(), item.hype().velocity(), position, sellable,
                    maxPositionPerTicker, Math.min(perTickerBudgetMinor, remainingBudgetMinor));
            if (plan.isEmpty()) {
                emptyPlans.add(item);
                continue;
            }
            long bidCost = 0L;
            for (QuoteLevel level : plan.bids()) {
                bidCost = addClamped(bidCost,
                        QuotingStrategy.estimatedBuyCostMinor(level.priceMinor(), level.quantity()));
            }
            remainingBudgetMinor = Math.max(0L, remainingBudgetMinor - bidCost);
            int orderRefStart = refs.size();
            List<ExchangeClient.BatchOrderCommand> tickerCommands = new ArrayList<>();
            for (QuoteLevel level : plan.bids()) {
                commands.add(new ExchangeClient.BatchOrderCommand(UUID.randomUUID().toString(),
                        PlaceOrderRequest.limit(item.ticker(), Side.BUY, level.quantity(), level.priceMinor())));
                refs.add(new FastOrderRef(item.ticker(), Side.BUY, level, orderRefStart++));
            }
            for (QuoteLevel level : plan.asks()) {
                commands.add(new ExchangeClient.BatchOrderCommand(UUID.randomUUID().toString(),
                        PlaceOrderRequest.limit(item.ticker(), Side.SELL, level.quantity(), level.priceMinor())));
                refs.add(new FastOrderRef(item.ticker(), Side.SELL, level, orderRefStart++));
            }
            toPlace.add(new FastTicker(item.ticker(), item.instrument(), item.hype(), item.openOrders(),
                    position, plan, item.reason()));
            metrics.setFairPrice(item.ticker(), plan.fairPriceMinor());
        }

        for (FastTicker item : emptyPlans) {
            states.remove(item.ticker());
            metrics.clearFairPrice(item.ticker());
            lastAttemptNanos.put(item.ticker(), time.nanoTime());
            log.warn("ticker={} reason=no_quotable_levels fair={} position={}",
                    item.ticker(), item.plan().fairPriceMinor(), item.position());
        }

        List<ExchangeClient.BatchPlaceOutcome> outcomes = new ArrayList<>();
        if (!commands.isEmpty()) {
            List<List<Integer>> indexChunks = partitionIndices(commands.size(), BATCH_LIMIT);
            List<List<ExchangeClient.BatchPlaceOutcome>> results = parallelMap(indexChunks, chunk -> {
                List<ExchangeClient.BatchOrderCommand> batch = chunk.stream().map(commands::get).toList();
                return exchange.placeOrdersBatch(batch, deadline);
            });
            for (int c = 0; c < results.size(); c++) {
                outcomes.addAll(results.get(c));
            }
        }

        Map<String, FastPlacement> placements = new HashMap<>();
        for (FastTicker item : toPlace) {
            placements.put(item.ticker(), new FastPlacement(item, new ArrayList<>(), null));
        }
        for (int i = 0; i < refs.size() && i < outcomes.size(); i++) {
            FastOrderRef ref = refs.get(i);
            ExchangeClient.BatchPlaceOutcome outcome = outcomes.get(i);
            FastPlacement placement = placements.get(ref.ticker());
            if (placement == null) {
                continue;
            }
            if (outcome != null && outcome.success() && outcome.order() != null) {
                metrics.orderPlaced(ref.side(), "success");
                Order order = outcome.order();
                if (order.orderId() != null && !order.orderId().isBlank()) {
                    placement.orderIds().add(order.orderId());
                }
            } else {
                metrics.orderPlaced(ref.side(), "error");
                ExchangeApiException mapped = outcome == null
                        ? ExchangeApiException.Unavailable.protocol("MISSING_BATCH_RESULT",
                        "order batch omitted item " + i)
                        : batchException(outcome.errorCode(), outcome.errorMessage());
                if (placement.failure() == null) {
                    placement.failure = mapped;
                }
            }
        }

        ExchangeApiException fatal = null;
        for (FastTicker item : toPlace) {
            FastPlacement placement = placements.get(item.ticker());
            if (placement == null) {
                continue;
            }
            int cancelled = (int) item.openOrders().stream()
                    .filter(order -> cancelOutcomes.getOrDefault(order.orderId(), null) != null
                            && cancelOutcomes.get(order.orderId()).success())
                    .count();
            states.put(item.ticker(), new TickerState(item.plan().fairPriceMinor(),
                    List.copyOf(placement.orderIds()),
                    placement.failure() == null ? 0 : failuresOf(states.get(item.ticker())),
                    0L));
            lastAttemptNanos.put(item.ticker(), time.nanoTime());
            log.info("ticker={} reason={} fair={} position={} cancelled={} placed={} failed={}",
                    item.ticker(), item.reason(), item.plan().fairPriceMinor(), item.position(),
                    cancelled, placement.orderIds().size(),
                    placement.failure() == null ? "none" : placement.failure().code());
            if (placement.failure() != null) {
                if (placement.failure() instanceof ExchangeApiException.RateLimited
                        || placement.failure() instanceof ExchangeApiException.Unauthorized) {
                    if (fatal == null) {
                        fatal = placement.failure();
                    }
                } else {
                    onQuotingFailure(item.ticker(), placement.failure());
                }
            }
        }
        if (fatal != null) {
            throw fatal;
        }
    }

    private static <T, R> List<R> parallelMap(List<T> items, Function<T, R> fn) {
        if (items.isEmpty()) {
            return List.of();
        }
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<R>> futures = items.stream().map(item -> executor.submit(() -> fn.apply(item))).toList();
            List<R> results = new ArrayList<>(futures.size());
            for (Future<R> future : futures) {
                try {
                    results.add(future.get());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("interrupted while waiting for exchange batch", e);
                } catch (ExecutionException e) {
                    Throwable cause = e.getCause();
                    if (cause instanceof RuntimeException runtime) {
                        throw runtime;
                    }
                    throw new IllegalStateException("exchange batch failed", cause);
                }
            }
            return results;
        }
    }

    private static <T> List<List<T>> partition(List<T> items, int size) {
        List<List<T>> chunks = new ArrayList<>();
        for (int i = 0; i < items.size(); i += size) {
            chunks.add(items.subList(i, Math.min(items.size(), i + size)));
        }
        return chunks;
    }

    private static List<List<Integer>> partitionIndices(int total, int size) {
        List<List<Integer>> chunks = new ArrayList<>();
        for (int i = 0; i < total; i += size) {
            List<Integer> chunk = new ArrayList<>();
            for (int j = i; j < Math.min(total, i + size); j++) {
                chunk.add(j);
            }
            chunks.add(chunk);
        }
        return chunks;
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
                             Deadline deadline,
                             long perTickerBudgetMinor,
                             CashPool cashPool) {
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
            lastAttemptNanos.put(ticker, time.nanoTime());
            long position = positions.getOrDefault(ticker, 0L);
            long sellable = sellablePositions.getOrDefault(ticker, 0L);
            // Existing bids on this ticker will be released before replacement, so include their
            // conservative reservation when deciding whether the resting quote already matches.
            long releasedByTicker = openBuyCostMinor(openOrders);
            long tickerBudgetMinor = Math.min(perTickerBudgetMinor,
                    addClamped(cashPool.available(), releasedByTicker));
            QuotePlan plan = strategy.plan(ticker, instrument.basePriceMinor(),
                    hypeSignal.index(), hypeSignal.velocity(), position, sellable,
                    maxPositionPerTicker, tickerBudgetMinor);
            if (plan.isEmpty()) {
                log.warn("ticker={} reason=no_quotable_levels fair={} position={}", ticker, plan.fairPriceMinor(), position);
                List<String> clearedIds = new ArrayList<>();
                CancelResult cleared = cancelQuotes(openOrders, deadline, Set.of(), clearedIds);
                cashPool.release(cleared.releasedBuyMinor());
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
            cashPool.release(cancelResult.releasedBuyMinor());
            int cancelled = cancelResult.cancelled();
            if (cancelResult.failure() != null) {
                // The old quotes are still live; placing a replacement plan would duplicate them.
                recordQuotingFailure(ticker, state, plan.fairPriceMinor(), trackedOrderIds, cancelResult.failure());
                return;
            }
            QuotePlan placementPlan = strategy.plan(ticker, instrument.basePriceMinor(),
                    hypeSignal.index(), hypeSignal.velocity(), position, sellable,
                    maxPositionPerTicker, Math.min(perTickerBudgetMinor, cashPool.available()));
            PlaceResult placed;
            try {
                placed = place(ticker, placementPlan, deadline, trackedOrderIds, inFlight);
            } catch (RuntimeException e) {
                if (!trackedOrderIds.isEmpty() || inFlight.get() != null) {
                    // Record orders already placed/kept plus any single POST whose response timed out
                    // after sending, so the next cycle does not treat our own resting quote as foreign.
                    states.put(ticker, new TickerState(placementPlan.fairPriceMinor(), List.copyOf(trackedOrderIds),
                            failuresOf(state), 0L, inFlight.get()));
                }
                throw e;
            }
            cashPool.spend(placed.buyCashSpentMinor());
            states.put(ticker, new TickerState(placementPlan.fairPriceMinor(), placed.orderIds(),
                    placed.failure() == null ? 0 : failuresOf(state), 0L, inFlight.get()));

            log.info("ticker={} reason={} fair={} position={} cancelled={} placed={} failed={}",
                    ticker, reason, placementPlan.fairPriceMinor(), position, cancelled,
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
        long releasedBuyMinor = 0L;
        ExchangeApiException failure = null;
        if (openOrders.size() > BATCH_THRESHOLD) {
            List<String> ids = openOrders.stream()
                    .map(Order::orderId)
                    .filter(id -> id != null && !id.isBlank())
                    .toList();
            List<ExchangeClient.BatchCancelOutcome> outcomes;
            try {
                outcomes = exchange.cancelOrdersBatch(ids, deadline);
            } catch (ExchangeApiException.RateLimited | ExchangeApiException.Unauthorized e) {
                throw e;
            } catch (ExchangeApiException e) {
                survivingIds.addAll(ids);
                return new CancelResult(0, 0L, e);
            }
            Map<String, ExchangeClient.BatchCancelOutcome> byId = new HashMap<>();
            for (ExchangeClient.BatchCancelOutcome outcome : outcomes) {
                if (outcome.orderId() != null) {
                    byId.put(outcome.orderId().toString(), outcome);
                }
            }
            for (Order order : openOrders) {
                if (order.orderId() == null || order.orderId().isBlank()) {
                    continue;
                }
                ExchangeClient.BatchCancelOutcome outcome = byId.get(order.orderId());
                if (outcome != null && outcome.success()) {
                    cancelled++;
                    if (order.side() == Side.BUY) {
                        releasedBuyMinor = addClamped(releasedBuyMinor,
                                QuotingStrategy.estimatedBuyCostMinor(order.priceOrZero(), remainingQuantity(order)));
                    }
                } else if (outcome != null && isAlreadyGone(outcome.errorCode())) {
                    log.info("ticker={} order={} reason=order_already_gone code={}",
                            order.ticker(), order.orderId(), outcome.errorCode());
                } else {
                    survivingIds.add(order.orderId());
                    ExchangeApiException mapped = outcome == null
                            ? ExchangeApiException.Unavailable.protocol("MISSING_BATCH_RESULT",
                                    "cancel batch omitted order")
                            : batchException(outcome.errorCode(), outcome.errorMessage());
                    log.warn("ticker={} order={} reason=cancel_failed code={}",
                            order.ticker(), order.orderId(), mapped.code());
                    if (failure == null) {
                        failure = mapped;
                    }
                }
            }
            return new CancelResult(cancelled, releasedBuyMinor, failure);
        }
        for (Order order : openOrders) {
            if (order.orderId() == null || order.orderId().isBlank()) {
                continue;
            }
            try {
                exchange.cancelOrder(order.orderId(), deadline);
                cancelled++;
                if (order.side() == Side.BUY) {
                    releasedBuyMinor = addClamped(releasedBuyMinor,
                            QuotingStrategy.estimatedBuyCostMinor(order.priceOrZero(), remainingQuantity(order)));
                }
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
        return new CancelResult(cancelled, releasedBuyMinor, failure);
    }

    /**
     * Places every level of the plan. A business rejection of the bid side (typically
     * INSUFFICIENT_FUNDS) must not hide the ask side: sells are equally needed for liquidity.
     * Transport/rate-limit failures still stop the ticker immediately.
     */
    private PlaceResult place(String ticker, QuotePlan plan, Deadline deadline,
                              List<String> orderIds, AtomicReference<PendingLevel> inFlight) {
        List<PlannedOrder> all = new ArrayList<>(plan.bids().size() + plan.asks().size());
        for (QuoteLevel level : plan.bids()) {
            all.add(new PlannedOrder(Side.BUY, level));
        }
        for (QuoteLevel level : plan.asks()) {
            all.add(new PlannedOrder(Side.SELL, level));
        }
        if (all.size() > BATCH_THRESHOLD) {
            return placeBatch(ticker, all, deadline, orderIds, inFlight);
        }
        SideResult bids = placeSide(ticker, Side.BUY, plan.bids(), deadline, orderIds, inFlight);
        ExchangeApiException failure = bids.failure();
        if (failure == null || failure instanceof ExchangeApiException.Unprocessable) {
            SideResult asks = placeSide(ticker, Side.SELL, plan.asks(), deadline, orderIds, inFlight);
            ExchangeApiException askFailure = asks.failure();
            if (failure == null) {
                failure = askFailure;
            } else if (askFailure != null && !(askFailure instanceof ExchangeApiException.Unprocessable)) {
                failure = askFailure;
            }
        }
        return new PlaceResult(List.copyOf(orderIds), failure, bids.spentMinor());
    }

    private PlaceResult placeBatch(String ticker, List<PlannedOrder> planned, Deadline deadline,
                                   List<String> orderIds, AtomicReference<PendingLevel> inFlight) {
        List<ExchangeClient.BatchOrderCommand> commands = new ArrayList<>(planned.size());
        for (PlannedOrder item : planned) {
            QuoteLevel level = item.level();
            commands.add(new ExchangeClient.BatchOrderCommand(UUID.randomUUID().toString(),
                    PlaceOrderRequest.limit(ticker, item.side(), level.quantity(), level.priceMinor())));
        }
        if (!planned.isEmpty()) {
            QuoteLevel first = planned.get(0).level();
            inFlight.set(new PendingLevel(planned.get(0).side(), first.priceMinor(), first.quantity(), time.now()));
        }
        List<ExchangeClient.BatchPlaceOutcome> outcomes;
        try {
            outcomes = exchange.placeOrdersBatch(commands, deadline);
        } catch (ExchangeApiException e) {
            for (PlannedOrder item : planned) {
                metrics.orderPlaced(item.side(), "error");
            }
            return new PlaceResult(List.copyOf(orderIds), e, 0L);
        }
        inFlight.set(null);
        long spentMinor = 0L;
        ExchangeApiException failure = null;
        for (int i = 0; i < planned.size(); i++) {
            PlannedOrder item = planned.get(i);
            QuoteLevel level = item.level();
            ExchangeClient.BatchPlaceOutcome outcome = i < outcomes.size() ? outcomes.get(i) : null;
            if (outcome != null && outcome.success() && outcome.order() != null) {
                metrics.orderPlaced(item.side(), "success");
                if (item.side() == Side.BUY) {
                    spentMinor = addClamped(spentMinor,
                            QuotingStrategy.estimatedBuyCostMinor(level.priceMinor(), level.quantity()));
                }
                Order order = outcome.order();
                if (order.orderId() != null && !order.orderId().isBlank()) {
                    orderIds.add(order.orderId());
                }
            } else {
                metrics.orderPlaced(item.side(), "error");
                ExchangeApiException mapped = outcome == null
                        ? ExchangeApiException.Unavailable.protocol("MISSING_BATCH_RESULT",
                                "order batch omitted item " + i)
                        : batchException(outcome.errorCode(), outcome.errorMessage());
                if (failure == null) {
                    failure = mapped;
                }
            }
        }
        return new PlaceResult(List.copyOf(orderIds), failure, spentMinor);
    }

    private static boolean isAlreadyGone(String code) {
        if (code == null) {
            return false;
        }
        return code.contains("NOT_FOUND") || code.contains("NOT_CANCELLABLE") || code.contains("CONFLICT");
    }

    private static ExchangeApiException batchException(String code, String message) {
        String safeCode = code == null || code.isBlank() ? "EXCHANGE_ERROR" : code;
        String detail = message == null ? "" : message;
        if (safeCode.contains("RATE_LIMIT")) {
            return new ExchangeApiException.RateLimited(safeCode, 1L, detail);
        }
        if (safeCode.contains("UNAUTHORIZED") || safeCode.contains("FORBIDDEN")) {
            return new ExchangeApiException.Unauthorized(safeCode, detail);
        }
        if (safeCode.contains("NOT_FOUND")) {
            return new ExchangeApiException.NotFound(safeCode, detail);
        }
        return new ExchangeApiException.Unprocessable(safeCode, detail);
    }

    private SideResult placeSide(String ticker, Side side, List<QuoteLevel> levels, Deadline deadline,
                                 List<String> orderIds, AtomicReference<PendingLevel> inFlight) {
        long spentMinor = 0L;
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
                if (side == Side.BUY) {
                    spentMinor = addClamped(spentMinor,
                            QuotingStrategy.estimatedBuyCostMinor(level.priceMinor(), level.quantity()));
                }
                if (order != null && order.orderId() != null && !order.orderId().isBlank()) {
                    orderIds.add(order.orderId());
                }
            } catch (ExchangeApiException e) {
                if (!(e instanceof ExchangeApiException.Unavailable)) {
                    inFlight.set(null);
                }
                metrics.orderPlaced(side, "error");
                return new SideResult(e, spentMinor);
            }
        }
        return new SideResult(null, spentMinor);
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
        cashBalanceMinor = Math.max(0L, portfolio.balanceMinor() == null ? 0L : portfolio.balanceMinor());
        cashReservedMinor = Math.max(0L, portfolio.reservedMinor() == null ? 0L : portfolio.reservedMinor());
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

    private static boolean hasBothQuoteSides(List<Order> openOrders) {
        boolean bid = false;
        boolean ask = false;
        for (Order order : openOrders) {
            if (order == null || !order.isOpen()) {
                continue;
            }
            if (order.side() == Side.BUY) {
                bid = true;
            } else if (order.side() == Side.SELL) {
                ask = true;
            }
            if (bid && ask) {
                return true;
            }
        }
        return false;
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

    private static long openBuyCostMinor(List<Order> openOrders) {
        long total = 0L;
        for (Order order : openOrders) {
            if (order == null || order.side() != Side.BUY) {
                continue;
            }
            long remaining = remainingQuantity(order);
            if (remaining > 0) {
                total = addClamped(total, QuotingStrategy.estimatedBuyCostMinor(order.priceOrZero(), remaining));
            }
        }
        return total;
    }

    private static long remainingQuantity(Order order) {
        if (order == null || order.quantity() == null) {
            return 0L;
        }
        long quantity = Math.max(0L, order.quantity());
        long filled = Math.max(0L, order.filled());
        return Math.max(0L, quantity - filled);
    }

    private static long addClamped(long left, long right) {
        if (right <= 0) {
            return left;
        }
        if (left > Long.MAX_VALUE - right) {
            return Long.MAX_VALUE;
        }
        return left + right;
    }

    private ReentrantLock lockFor(String ticker) {
        return tickerLocks.computeIfAbsent(ticker, key -> new ReentrantLock());
    }

    /** What was last quoted for a ticker, plus the retry bookkeeping of a failing ticker. */
    private record FastTicker(String ticker, Instrument instrument, MarketDataClient.HypeSignal hype,
                              List<Order> openOrders, long position, QuotePlan plan, String reason) {
    }

    private record FastOrderRef(String ticker, Side side, QuoteLevel level, int index) {
    }

    private static final class FastPlacement {
        private final FastTicker item;
        private final List<String> orderIds;
        private ExchangeApiException failure;

        private FastPlacement(FastTicker item, List<String> orderIds, ExchangeApiException failure) {
            this.item = item;
            this.orderIds = orderIds;
            this.failure = failure;
        }

        private FastTicker item() {
            return item;
        }

        private List<String> orderIds() {
            return orderIds;
        }

        private ExchangeApiException failure() {
            return failure;
        }
    }

    private record PlannedOrder(Side side, QuoteLevel level) {
    }

    private record PendingLevel(Side side, long priceMinor, long quantity, Instant attemptedAt) {
    }

    private record TickerState(long quotedFairMinor, List<String> placedOrderIds, int failures,
                               long retryAfterNanos, PendingLevel unconfirmed) {
        TickerState(long quotedFairMinor, List<String> placedOrderIds, int failures, long retryAfterNanos) {
            this(quotedFairMinor, placedOrderIds, failures, retryAfterNanos, null);
        }
    }

    private record CancelResult(int cancelled, long releasedBuyMinor, ExchangeApiException failure) {
    }

    private record PlaceResult(List<String> orderIds, ExchangeApiException failure, long buyCashSpentMinor) {
    }

    private record SideResult(ExchangeApiException failure, long spentMinor) {
    }

    /**
     * Cycle-local view of unreserved cash. Successful cancels credit the conservative reservation
     * they free; successful bid placements debit the same conservative cost. Both are estimates in
     * the conservative direction, so bidding never promises more than the portfolio free balance.
     */
    private static final class CashPool {
        private long availableMinor;

        CashPool(long availableMinor) {
            this.availableMinor = Math.max(0L, availableMinor);
        }

        long available() {
            return availableMinor;
        }

        void release(long amountMinor) {
            if (amountMinor > 0) {
                availableMinor = addClamped(availableMinor, amountMinor);
            }
        }

        void spend(long amountMinor) {
            if (amountMinor > 0) {
                availableMinor = amountMinor >= availableMinor ? 0L : availableMinor - amountMinor;
            }
        }
    }
}
