package io.lolance.marketmaker.exchange;

import io.lolance.marketmaker.config.MarketMakerProperties;
import io.lolance.marketmaker.exchange.model.Instrument;
import io.lolance.marketmaker.exchange.model.Order;
import io.lolance.marketmaker.exchange.model.PlaceOrderRequest;
import io.lolance.marketmaker.exchange.model.Portfolio;
import io.lolance.marketmaker.http.Deadline;
import io.lolance.marketmaker.http.HttpSupport;
import io.lolance.marketmaker.http.HttpTransport;
import io.lolance.marketmaker.http.RawResponse;
import io.lolance.marketmaker.http.RequestPacer;
import io.lolance.marketmaker.http.TransportException;
import io.lolance.marketmaker.time.TimeSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;

import java.net.URI;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The only way the market maker talks to the exchange: the public REST API (§7.2 / §7.10), with the
 * market-maker API key.
 *
 * <p>One {@link HttpTransport} (one {@code HttpClient}) is shared by the whole process; every call
 * is bounded by the cycle {@link Deadline}, paced below the exchange's 50 rps market-maker limit and
 * every response body is read through a size limit.</p>
 *
 * <p>Failure policy:</p>
 * <ul>
 *   <li>401 / 404 / 409 / 422 — typed exception, never retried;</li>
 *   <li>429 — {@code Retry-After} (delta-seconds or HTTP-date) is honored by putting the whole
 *       client into a capped backoff window; the rejected call is not retried inline and later
 *       calls fail fast without I/O;</li>
 *   <li>502 / 503 / 504 and transport failures (timeout / connection reset) — retried once with the
 *       exact same request, so order placement reuses the same {@code Idempotency-Key};</li>
 *   <li>unparsable or oversized body — {@link ExchangeApiException.Unavailable}, never retried.</li>
 * </ul>
 *
 * <p>The API key is sent as {@code X-API-Key} and is never logged.</p>
 */
@Component
public class ExchangeClient {

    private static final Logger log = LoggerFactory.getLogger(ExchangeClient.class);

    /** The exchange clamps {@code size} to 100, so a page is always this big. */
    static final int PAGE_SIZE = 100;
    private static final int MAX_ATTEMPTS = 2;
    private static final Duration DEFAULT_RETRY_AFTER = Duration.ofSeconds(1);
    private static final Set<Integer> RETRYABLE_STATUS = Set.of(502, 503, 504);
    private static final Pattern PROBLEM_CODE = Pattern.compile("\"code\"\\s*:\\s*\"([^\"]+)\"");

    private final HttpTransport transport;
    private final RequestPacer pacer;
    private final TimeSource time;
    private final String baseUrl;
    private final String apiKey;
    private final Duration requestTimeout;
    private final Duration maxBackoff;
    private final AtomicLong backoffUntilNanos = new AtomicLong(0L);

    /** Circuit breaker: guards against hammering a repeatedly failing exchange. */
    private enum CircuitState { CLOSED, OPEN, HALF_OPEN }
    private final int circuitBreakerFailureThreshold;
    private final long circuitBreakerWindowNanos;
    private final long circuitBreakerCooldownNanos;
    private final AtomicReference<CircuitState> circuitState = new AtomicReference<>(CircuitState.CLOSED);
    private final ConcurrentLinkedDeque<Long> failureTimestamps = new ConcurrentLinkedDeque<>();
    private final AtomicLong circuitOpenedAtNanos = new AtomicLong(0L);
    private final Object circuitMonitor = new Object();
    private long nextTrialId;
    private long halfOpenTrialOwner;

    public ExchangeClient(MarketMakerProperties properties, HttpTransport transport, RequestPacer pacer,
                          TimeSource time) {
        this.transport = transport;
        this.pacer = pacer;
        this.time = time;
        this.baseUrl = HttpSupport.stripTrailingSlash(properties.exchangeUrl());
        this.apiKey = properties.apiKey();
        this.requestTimeout = Duration.ofMillis(properties.requestTimeoutMs());
        this.maxBackoff = Duration.ofSeconds(properties.maxBackoffSeconds());
        this.circuitBreakerFailureThreshold = properties.circuitBreakerFailureThreshold();
        this.circuitBreakerWindowNanos = properties.circuitBreakerWindowMs() * 1_000_000L;
        this.circuitBreakerCooldownNanos = properties.circuitBreakerCooldownMs() * 1_000_000L;
    }

    public List<Instrument> listInstruments(Deadline deadline) {
        Instrument[] instruments = parse(execute("GET", "/api/instruments", null, null, deadline),
                Instrument[].class, "instruments");
        return java.util.Arrays.stream(instruments).filter(Objects::nonNull).toList();
    }

    /**
     * Places one new LIMIT order. The caller owns the idempotency key: a retry inside this method
     * reuses the key, so a retried POST can never create two orders.
     */
    public Order placeOrder(PlaceOrderRequest order, String idempotencyKey, Deadline deadline) {
        Objects.requireNonNull(order, "order");
        String key = (idempotencyKey == null || idempotencyKey.isBlank())
                ? UUID.randomUUID().toString()
                : idempotencyKey;
        // 201 = created, 200 = idempotent replay of the same order (contract §7.2).
        return parse(execute("POST", "/api/orders", writeJson(order), key, deadline, 201, 200),
                Order.class, "order");
    }

    public record BatchOrderCommand(String idempotencyKey, PlaceOrderRequest order) {
    }

    public record BatchPlaceOutcome(boolean success, Order order, String errorCode, String errorMessage) {
    }

    public record BatchCancelOutcome(UUID orderId, boolean success, Order order, String errorCode, String errorMessage) {
    }

    private record BatchPlaceItem(String idempotencyKey, PlaceOrderRequest order) {
    }

    private record BatchPlaceRow(int index, boolean success, Order order, String errorCode, String errorMessage) {
    }

    private record BatchCancelRow(UUID orderId, boolean success, Order order, String errorCode, String errorMessage) {
    }

    /** Places several orders in one exchange call; per-item failures are returned, not thrown. */
    public List<BatchPlaceOutcome> placeOrdersBatch(List<BatchOrderCommand> commands, Deadline deadline) {
        List<BatchPlaceItem> items = commands.stream()
                .map(command -> new BatchPlaceItem(command.idempotencyKey(), command.order()))
                .toList();
        RawResponse response = execute("POST", "/api/orders/batch",
                writeJson(java.util.Map.of("items", items)), null, deadline);
        List<BatchPlaceRow> rows = parseRows(response, BatchPlaceRow.class, "order batch");
        BatchPlaceOutcome[] outcomes = new BatchPlaceOutcome[commands.size()];
        for (BatchPlaceRow row : rows) {
            if (row != null && row.index() >= 0 && row.index() < outcomes.length) {
                outcomes[row.index()] = new BatchPlaceOutcome(row.success(), row.order(), row.errorCode(), row.errorMessage());
            }
        }
        List<BatchPlaceOutcome> result = new ArrayList<>(commands.size());
        for (int i = 0; i < outcomes.length; i++) {
            result.add(outcomes[i] != null ? outcomes[i]
                    : new BatchPlaceOutcome(false, null, "MISSING_BATCH_RESULT", "exchange omitted batch item " + i));
        }
        return result;
    }

    /** Cancels several orders in one exchange call; per-item failures are returned, not thrown. */
    public List<BatchCancelOutcome> cancelOrdersBatch(List<String> orderIds, Deadline deadline) {
        RawResponse response = execute("POST", "/api/orders/cancel-batch",
                writeJson(java.util.Map.of("orderIds", orderIds)), null, deadline);
        List<BatchCancelRow> rows = parseRows(response, BatchCancelRow.class, "cancel batch");
        return rows.stream()
                .filter(Objects::nonNull)
                .map(row -> new BatchCancelOutcome(row.orderId(), row.success(), row.order(),
                        row.errorCode(), row.errorMessage()))
                .toList();
    }

    public Order cancelOrder(String orderId, Deadline deadline) {
        return parse(execute("DELETE", "/api/orders/" + HttpSupport.encodePath(orderId), null, null, deadline),
                Order.class, "cancelled order");
    }

    /**
     * The market maker's resting orders, read to the last page.
     *
     * <p>The exchange returns a bare array clamped to 100 rows and offers only {@code page}, so a
     * single request goes blind after ~16 quoted tickers. Both statuses that can rest in the book are
     * swept (the {@code status} filter is exact: {@code OPEN} does not include partially filled
     * orders) and each status is paginated until a short page. Pages are bounded by the cycle
     * deadline rather than a fixed page cap, so a long book is never silently truncated: an
     * exchange that keeps returning full pages until the deadline fails the cycle with
     * {@code Deadline.Exceeded} instead of hiding orders.</p>
     */
    public List<Order> listAllOpenOrders(Deadline deadline) {
        return parseList(execute("GET", "/api/orders/open", null, null, deadline), "open orders");
    }

    public List<Order> listOpenOrders(Deadline deadline) {
        List<Order> orders = new ArrayList<>();
        for (String status : List.of("OPEN", "PARTIALLY_FILLED")) {
            for (int page = 0; ; page++) {
                String path = "/api/orders?status=" + status + "&size=" + PAGE_SIZE + "&page=" + page;
                List<Order> batch = parseList(execute("GET", path, null, null, deadline), "orders " + status);
                orders.addAll(batch);
                if (batch.size() < PAGE_SIZE) {
                    break;
                }
            }
        }
        return List.copyOf(orders);
    }

    public Portfolio getPortfolio(Deadline deadline) {
        return parse(execute("GET", "/api/portfolio", null, null, deadline), Portfolio.class, "portfolio");
    }

    private RawResponse execute(String method, String pathAndQuery, String body, String idempotencyKey,
                                Deadline deadline, int... okStatuses) {
        int[] accepted = okStatuses.length == 0 ? new int[]{200} : okStatuses;
        long trialToken = 0L;
        for (int attempt = 1; ; attempt++) {
            trialToken = checkCircuit(trialToken);
            try {
                failFastDuringBackoff();
                pacer.await(deadline);
                HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + pathAndQuery))
                        .header("Accept", "application/json")
                        .method(method, body == null
                                ? HttpRequest.BodyPublishers.noBody()
                                : HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
                if (!apiKey.isBlank()) {
                    builder.header("X-API-Key", apiKey);
                }
                if (idempotencyKey != null) {
                    builder.header("Idempotency-Key", idempotencyKey);
                }
                if (body != null) {
                    builder.header("Content-Type", "application/json");
                }

                RawResponse response;
                try {
                    response = transport.send(builder, requestTimeout, deadline);
                } catch (TransportException e) {
                    if (!e.retryable() || attempt >= MAX_ATTEMPTS) {
                        recordFailure(trialToken);
                        throw ExchangeApiException.Unavailable.protocol(e.code(), "exchange transport failure: " + e.code());
                    }
                    log.debug("reason=retryable_transport_failure attempt={} code={}", attempt, e.code());
                    sleepBackoff(attempt, DEFAULT_RETRY_AFTER, deadline);
                    continue;
                }
                if (isAccepted(response.status(), accepted)) {
                    recordSuccess(trialToken);
                    return response;
                }
                if (response.status() == 429) {
                    // Rate limiting means the exchange is reachable, not that it is failing.
                    recordReachable(trialToken);
                    throw applyBackoff(response);
                }
                if (response.status() >= 400 && response.status() < 500) {
                    // A business rejection (422 insufficient funds, etc.) proves the exchange processed
                    // the call; counting it as an outage would let normal trading open the breaker.
                    recordReachable(trialToken);
                    throw mapStatus(response);
                }
                if (RETRYABLE_STATUS.contains(response.status()) && attempt < MAX_ATTEMPTS) {
                    log.debug("reason=retryable_status status={} attempt={}", response.status(), attempt);
                    sleepBackoff(attempt, retryAfter(response), deadline);
                    continue;
                }
                recordFailure(trialToken);
                throw mapStatus(response);
            } catch (RuntimeException e) {
                // Release only this call's half-open trial on a pre-flight abort; a terminal
                // result has already resolved the trial and cleared ownership.
                releaseTrial(trialToken);
                throw e;
            }
        }
    }

    private void failFastDuringBackoff() {
        long until = backoffUntilNanos.get();
        long now = time.nanoTime();
        if (until > now) {
            long seconds = Math.max(1L, (until - now + 999_999_999L) / 1_000_000_000L);
            throw new ExchangeApiException.RateLimited(
                    "RATE_LIMITED", seconds, "exchange backoff window is still active");
        }
    }

    /**
     * Circuit breaker guard: rejects calls outright when the exchange has been failing repeatedly,
     * instead of letting every cycle hammer a broken upstream. States:
     * <ul>
     *   <li>CLOSED — calls pass through; failures are counted.</li>
     *   <li>OPEN — all calls fail fast until the cooldown elapses.</li>
     *   <li>HALF_OPEN — one trial call is allowed; success closes the circuit, failure reopens it.</li>
     * </ul>
     */
    private long checkCircuit(long previousToken) {
        synchronized (circuitMonitor) {
            long now = time.nanoTime();
            CircuitState state = circuitState.get();
            if (state == CircuitState.OPEN) {
                long opened = circuitOpenedAtNanos.get();
                if (now - opened < circuitBreakerCooldownNanos) {
                    long remainingMs = Math.max(1L,
                            (opened + circuitBreakerCooldownNanos - now + 999_999L) / 1_000_000L);
                    throw ExchangeApiException.Unavailable.protocol(
                            "CIRCUIT_OPEN", "exchange circuit breaker is open, retry in ~" + remainingMs + " ms");
                }
                circuitState.set(CircuitState.HALF_OPEN);
                halfOpenTrialOwner = ++nextTrialId;
                pruneFailures(now);
                return halfOpenTrialOwner;
            }
            if (state == CircuitState.HALF_OPEN) {
                if (previousToken != 0L && halfOpenTrialOwner == previousToken) {
                    pruneFailures(now);
                    return previousToken;
                }
                if (halfOpenTrialOwner == 0L) {
                    halfOpenTrialOwner = ++nextTrialId;
                    pruneFailures(now);
                    return halfOpenTrialOwner;
                }
                throw ExchangeApiException.Unavailable.protocol(
                        "CIRCUIT_OPEN", "exchange circuit breaker trial is already in flight");
            }
            pruneFailures(now);
            return 0L;
        }
    }

    private void recordSuccess(long trialToken) {
        synchronized (circuitMonitor) {
            CircuitState state = circuitState.get();
            if (state == CircuitState.HALF_OPEN) {
                if (trialToken == 0L || trialToken != halfOpenTrialOwner) {
                    return;
                }
                circuitState.set(CircuitState.CLOSED);
                failureTimestamps.clear();
                halfOpenTrialOwner = 0L;
                log.info("reason=circuit_breaker_closed action=exchange_recovered");
            } else if (state == CircuitState.CLOSED) {
                // Consecutive-failure semantics: any successful call resets the failure streak.
                failureTimestamps.clear();
            }
        }
    }

    /** A reachable response proves the exchange is alive; it resolves a half-open trial and resets the streak. */
    private void recordReachable(long trialToken) {
        synchronized (circuitMonitor) {
            CircuitState state = circuitState.get();
            if (state == CircuitState.HALF_OPEN) {
                if (trialToken == 0L || trialToken != halfOpenTrialOwner) {
                    return;
                }
                circuitState.set(CircuitState.CLOSED);
                failureTimestamps.clear();
                halfOpenTrialOwner = 0L;
                log.info("reason=circuit_breaker_closed action=exchange_reachable");
            } else if (state == CircuitState.CLOSED) {
                failureTimestamps.clear();
            }
        }
    }

    private void releaseTrial(long trialToken) {
        if (trialToken == 0L) {
            return;
        }
        synchronized (circuitMonitor) {
            if (circuitState.get() == CircuitState.HALF_OPEN && halfOpenTrialOwner == trialToken) {
                halfOpenTrialOwner = 0L;
            }
        }
    }

    private void recordFailure(long trialToken) {
        synchronized (circuitMonitor) {
            CircuitState state = circuitState.get();
            if (state == CircuitState.HALF_OPEN) {
                if (trialToken == 0L || trialToken != halfOpenTrialOwner) {
                    return;
                }
                halfOpenTrialOwner = 0L;
                openCircuitLocked();
                return;
            }
            if (state != CircuitState.CLOSED) {
                return;
            }
            long now = time.nanoTime();
            failureTimestamps.addLast(now);
            pruneFailures(now);
            if (failureCount() >= circuitBreakerFailureThreshold) {
                openCircuitLocked();
            }
        }
    }

    private void openCircuitLocked() {
        CircuitState state = circuitState.get();
        if (state == CircuitState.CLOSED || state == CircuitState.HALF_OPEN) {
            circuitState.set(CircuitState.OPEN);
            circuitOpenedAtNanos.set(time.nanoTime());
            failureTimestamps.clear();
            halfOpenTrialOwner = 0L;
            log.warn("reason=circuit_breaker_opened threshold={} window_ms={} cooldown_ms={}",
                    circuitBreakerFailureThreshold, circuitBreakerWindowNanos / 1_000_000L,
                    circuitBreakerCooldownNanos / 1_000_000L);
        }
    }

    private void pruneFailures(long now) {
        long cutoff = now - circuitBreakerWindowNanos;
        failureTimestamps.removeIf(ts -> ts < cutoff);
    }

    private long failureCount() {
        return failureTimestamps.size();
    }

    private ExchangeApiException.RateLimited applyBackoff(RawResponse response) {
        Duration wait = retryAfter(response);
        backoffUntilNanos.set(time.nanoTime() + wait.toNanos());
        log.debug("reason=rate_limited retry_after_s={}", wait.toSeconds());
        return new ExchangeApiException.RateLimited(
                "RATE_LIMITED", Math.max(1L, wait.toSeconds()), "exchange rate limited the market maker");
    }

    /** Retry-After as delta-seconds (RFC 9110 §10.2.3) or as an HTTP-date, capped. */
    Duration retryAfter(RawResponse response) {
        String raw = response.header("Retry-After");
        Duration parsed = raw == null || raw.isBlank() ? DEFAULT_RETRY_AFTER : parseRetryAfter(raw);
        if (parsed.isNegative() || parsed.isZero()) {
            parsed = DEFAULT_RETRY_AFTER;
        }
        return parsed.compareTo(maxBackoff) > 0 ? maxBackoff : parsed;
    }

    private Duration parseRetryAfter(String raw) {
        String value = raw.trim();
        try {
            return Duration.ofSeconds(Long.parseLong(value));
        } catch (NumberFormatException notSeconds) {
            try {
                Instant at = ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
                return Duration.ofSeconds(Math.max(1L, Duration.between(time.now(), at).toSeconds()));
            } catch (DateTimeParseException notADate) {
                return DEFAULT_RETRY_AFTER;
            }
        }
    }

    /** Capped exponential backoff with jitter; fails the cycle rather than sleeping past its budget. */
    private void sleepBackoff(int attempt, Duration base, Deadline deadline) {
        Duration ceiling = Duration.ofMillis(200L << Math.min(attempt - 1, 4));
        Duration wait = base.compareTo(ceiling) > 0 ? base : ceiling;
        long half = Math.max(1L, wait.toMillis() / 2);
        Duration jittered = Duration.ofMillis(half + ThreadLocalRandom.current().nextLong(half + 1));
        deadline.sleep(jittered);
    }

    private ExchangeApiException mapStatus(RawResponse response) {
        int status = response.status();
        String code = problemCode(response.body());
        String message = "exchange returned HTTP " + status;
        return switch (status) {
            case 401 -> new ExchangeApiException.Unauthorized(orDefault(code, "UNAUTHORIZED"), message);
            case 404 -> new ExchangeApiException.NotFound(orDefault(code, "NOT_FOUND"), message);
            case 409 -> new ExchangeApiException.Conflict(orDefault(code, "CONFLICT"), message);
            case 422 -> new ExchangeApiException.Unprocessable(orDefault(code, "UNPROCESSABLE"), message);
            case 502, 503, 504 -> ExchangeApiException.Unavailable.serverError(
                    orDefault(code, "UPSTREAM_UNAVAILABLE"), message);
            default -> ExchangeApiException.Unavailable.protocol(
                    orDefault(code, "UNEXPECTED_STATUS"), message);
        };
    }

    private <T> T parse(RawResponse response, Class<T> type, String what) {
        T value;
        try {
            value = transport.json().readValue(requireBody(response.body(), what), type);
        } catch (JacksonException e) {
            throw ExchangeApiException.Unavailable.protocol(
                    "INVALID_RESPONSE", "could not parse exchange " + what);
        }
        if (value == null) {
            throw ExchangeApiException.Unavailable.protocol(
                    "NULL_RESPONSE", "exchange returned a null body for " + what);
        }
        return value;
    }

    private <T> List<T> parseRows(RawResponse response, Class<T> type, String what) {
        try {
            List<T> rows = transport.json().readValue(requireBody(response.body(), what),
                    transport.json().getTypeFactory().constructCollectionType(List.class, type));
            return rows == null ? List.of() : rows;
        } catch (JacksonException e) {
            throw ExchangeApiException.Unavailable.protocol(
                    "INVALID_RESPONSE", "could not parse exchange " + what);
        }
    }

    private List<Order> parseList(RawResponse response, String what) {
        List<Order> orders;
        try {
            orders = transport.json().readValue(requireBody(response.body(), what), new TypeReference<List<Order>>() {
            });
        } catch (JacksonException e) {
            throw ExchangeApiException.Unavailable.protocol(
                    "INVALID_RESPONSE", "could not parse exchange " + what);
        }
        return orders == null ? List.of() : orders;
    }

    private String requireBody(String body, String what) {
        if (body == null || body.isBlank()) {
            throw ExchangeApiException.Unavailable.protocol(
                    "EMPTY_RESPONSE", "exchange returned an empty body for " + what);
        }
        return body;
    }

    private String writeJson(Object value) {
        try {
            return transport.json().writeValueAsString(value);
        } catch (JacksonException e) {
            throw ExchangeApiException.Unavailable.protocol(
                    "SERIALIZATION_ERROR", "could not serialize order request");
        }
    }

    private static boolean isAccepted(int status, int[] accepted) {
        for (int ok : accepted) {
            if (status == ok) {
                return true;
            }
        }
        return false;
    }

    private static String problemCode(String body) {
        if (body == null || body.isBlank()) {
            return null;
        }
        Matcher matcher = PROBLEM_CODE.matcher(body);
        return matcher.find() ? matcher.group(1) : null;
    }

    private static String orDefault(String value, String fallback) {
        return value == null ? fallback : value;
    }
}
