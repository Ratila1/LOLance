# market-maker

Service bot that provides liquidity on the LOLance meme exchange. It is a normal exchange player:
the only integration points are the public REST APIs of `exchange-service` and
`market-data-service` (spec §7.10, PLAN_DANIK §13). No database, no Kafka.

```
GET    exchange     /api/instruments                        -> what to quote (TRADING only)
GET    exchange     /api/orders?status=OPEN&size=100&page=N  -> own resting orders (paginated)
GET    exchange     /api/portfolio                          -> authoritative position per ticker
GET    market-data  /api/hype?tickers=A,B&window=1m
POST   exchange     /api/orders                             (X-API-Key + Idempotency-Key)
POST   exchange     /api/orders/batch                       (up to 100 orders, per-item results)
DELETE exchange     /api/orders/{orderId}
POST   exchange     /api/orders/cancel-batch                (up to 100 order ids, per-item results)
```

## Configuration

Everything is env-first; defaults are in `src/main/resources/application.yml`.

| Variable | Default | Meaning |
|---|---|---|
| `EXCHANGE_URL` | `http://localhost:8081` | exchange-service base URL; must be an absolute `http(s)` URL (validated at startup) |
| `MARKET_DATA_URL` | `http://localhost:8083` | market-data-service base URL; must be an absolute `http(s)` URL (validated at startup) |
| `MM_API_KEY` | empty | market-maker API key, must equal exchange `BOOTSTRAP_MM_API_KEY`. Empty key is logged as a warning at startup, all authenticated calls then fail with 401 |
| `MM_REFRESH_MS` | `250` | refresh loop period (fixed delay) |
| `MM_INITIAL_DELAY_MS` | `1000` | delay before the first cycle |
| `MM_SPREAD_MINOR` | `1` | distance between levels, minor units |
| `MM_LEVELS` | `3` | BUY levels and SELL levels per ticker |
| `MM_LEVEL_SIZE` | `100` | quantity of each level, `1..10000` (the exchange rejects an order larger than 10000) |
| `MM_FAIR_K` | `2.0` | fair-price formula `k` (elasticity of the hype level) |
| `MM_FAIR_H0` | `40000` | fair-price formula `h0`: upper-tail 1-minute index scale (p95 of the live feed); ordinary demand (~1400) stays near base |
| `MM_FAIR_MOMENTUM_WEIGHT` | `0.4` | weight of the momentum term in the fair-price multiplier |
| `MM_FAIR_MIN_MULTIPLIER` | `0.5` | lower clamp for the fair-price multiplier (price cannot collapse below half of base) |
| `MM_FAIR_MAX_MULTIPLIER` | `6.0` | upper clamp for the fair-price multiplier (maximum 6× base) |
| `MM_REPRICE_THRESHOLD_MINOR` | `1` | minimum absolute fair-price move that triggers cancel/replace |
| `MM_REPRICE_RELATIVE_THRESHOLD` | `0.01` | extra relative deadband: reprice only if fair price moved >= 1% from the last quoted price (`0` disables it) |
| `MM_SKEW_STRENGTH` | `0.2` | maximum relative fair-price shift caused by inventory, `0..1` (0 disables the skew) |
| `MM_MAX_POSITION_PER_TICKER` | `20000` | position limit per ticker, shares; the side that would grow the position past it is not quoted (`0` = unlimited) |
| `MM_HYPE_WINDOW` | `1m` | hype window passed to market-data; one of `1m`, `5m`, `15m`, `1h` (the windows market-data supports) |
| `MM_HYPE_MAX_AGE_SECONDS` | `600` | hype samples older than this are ignored (quoted at the base price) |
| `MM_CYCLE_BUDGET_MS` | `2000` | wall-clock budget for one whole cycle |
| `MM_CONNECT_TIMEOUT_MS` | `1000` | HTTP connect timeout |
| `MM_REQUEST_TIMEOUT_MS` | `2000` | per-request timeout (capped further by the cycle budget) |
| `MM_MAX_BACKOFF_SECONDS` | `30` | cap applied to `Retry-After` and to the retry backoff |
| `MM_MAX_REQUESTS_PER_SECOND` | `48` | client-side request pacing, below the exchange's 50 rps limit for `MARKET_MAKER` |
| `MM_FAILURE_BACKOFF_MAX_SECONDS` | `60` | cap of the per-ticker exponential backoff after a failed reprice |
| `MM_CIRCUIT_BREAKER_FAILURE_THRESHOLD` | `5` | consecutive failures within the window that trip the circuit breaker open |
| `MM_CIRCUIT_BREAKER_WINDOW_MS` | `60000` | time window (ms) for counting failures toward the circuit breaker threshold |
| `MM_CIRCUIT_BREAKER_COOLDOWN_MS` | `30000` | how long (ms) the circuit stays open before allowing a trial call |
| `SERVER_PORT` | `8093` | HTTP port (actuator only) |
| `MM_LOG_LEVEL` | `INFO` | logger level for `io.lolance.marketmaker` |

Actuator: `/actuator/health`, `/actuator/health/liveness`, `/actuator/health/readiness`,
`/actuator/prometheus`. Logs are JSON (ECS) and never contain the API key.

## Quoting model (ADR-0004 §3–4)

```
base = listing price (initialPriceMinor); trades do not change the multiplier anchor
level = ln(1 + hype / h0)
x = log2(clamp(velocity, 0.1, 5.0))
momentum = sign(x) * max(0, |x| - 0.75) * hype / (hype + h0 / 4)
multiplier = clamp(1 + k * level + momentumWeight * momentum,
                   minMultiplier, maxMultiplier)
fair = base * multiplier                                    // rounded to minor units, min 1
fair = fair - round(fair * skew * position / maxPosition)   // inventory skew, clamped to ±skew
bids = fair - spread * (i + 1), i = 0..N-1         // skipped when price <= 0; total qty capped by remaining position room
asks = fair + spread * (i + 1), i = 0..N-1         // skipped when price <= 0; total qty capped by sellable shares (long-only exchange)
```

`hype` is the 1-minute index (`views*1 + likes*5 + reposts*20`, decayed with the configured half-life)
and `velocity` is the current minute divided by its 15-minute average. Calibration against the live
ClickHouse feed (6143 ticker-minutes, 165 tickers): the weight of a normal minute has median 1405,
p90 13.3k, p95 31.4k, p99 136.6k and max 192.7k, while `velocity` is noisy over low volume and is
always 15 for the first reaction after a quiet period (because the current minute is included in its
own 15-minute average). The level term with `k=2.0, h0=40000` gives ordinary minutes (`<3000`) a
median multiplier of 1.04 (p90 1.13, p99 1.25), spikes at 50k+ a median ~4.1× and caps at 6× for
extreme viral demand. The momentum term subtracts a 0.75 log2 deadband (velocity in
`[2^-0.75, 2^0.75] ≈ [0.59, 1.68]` is neutral), clamps velocity and gates it by absolute hype, so an
ordinary low-volume velocity spike does not inflate the price, while a real rise adds upside and a
fade (velocity ≤ 0.5) pulls fair below the base, allowing prices to fall. Both terms are clamped to
`[0.5, 6.0]`. The old `k=0.5, h0=10, 5m` formula gave 300–500% for ordinary demand and could not
produce a fair price below the base, hence the recalibration.

The listing price is the fixed reference rather than the last traded price. Using the last trade as
`base` compounded every fill by the multiplier (steady 1.04× demand grew prices without bound), and
once hype decayed to zero the fair price stayed at the inflated last trade instead of reverting; it
also made historical fair-price candles jump because momentum was only applied to the live minute.
Now the same listing and hype always give the same fair price, and the inventory skew and position
cap limit market-making risk if the market trades away from it.

One cycle (all calls share one budget, `MM_CYCLE_BUDGET_MS`):

1. `GET /api/instruments`; only `TRADING` instruments with a usable base price are quoted.
2. `GET /api/orders` is paged (`status=OPEN` and `status=PARTIALLY_FILLED`, `size=100`, `page=0,1,…`)
   until a short page comes back, bounded by the cycle deadline rather than a fixed page cap. A
   single page is not enough: the exchange caps `size` at 100 and returns no total, so with 17+
   quoted tickers one page hides part of the book and the bot would place duplicate orders next to
   the invisible ones. A misbehaving exchange that keeps returning full pages fails the cycle at
   the deadline instead of silently truncating the list.
3. `GET /api/portfolio` supplies the position per ticker. It is the only inventory source; after a
   first successful load, an unavailable portfolio keeps the previous values (the inventory gauges
   then go stale on purpose, and `mm_inventory_unavailable_total` counts it) instead of being
   replaced by a net-filled approximation. On a cold start there are no previous values, so quoting
   is skipped until the first portfolio snapshot arrives; no orders are placed against a fabricated
   zero position.
4. Hype for all quoted tickers in one batch request. Samples older than `MM_HYPE_MAX_AGE_SECONDS` are
   dropped and logged per ticker, as is a ticker missing from the response. If market-data fails,
   `hype = 0` (`fair = base`) and one `WARN reason=hype_unavailable` is logged per cycle.
5. Tickers that disappeared, became non-`TRADING`, or lost a usable base price (`basePriceMinor <= 0`)
   are dropped: their own open orders are cancelled, their fair-price gauge is removed, quoting
   stops. This also works after a restart, because the cancellation set is derived from the bot's
   own resting orders, not only from in-memory state.
6. A resting level is considered in sync only when it is **unfilled** and its quantity matches the
   plan exactly, so a partial fill is topped up and a changed level size is applied. Otherwise the
   ticker's own orders are cancelled and the plan is placed: `N` LIMIT BUY below fair and `N` LIMIT
   SELL above fair, one fresh `Idempotency-Key` (UUID) per new order, recording what actually rests.
   Plans with more than two orders use the exchange batch endpoints (one cancel-batch call and one
   batch place call per ticker, bounded at 100 items) so a full three-level reprice costs two HTTP
   calls instead of twelve; per-item 422 rejections still leave the opposite side placed. An
   unchanged fair with matching resting orders causes no `POST`/`DELETE` traffic at all. Ask
   quantities are capped by the sellable share count and bid quantities by the remaining position
   room, so no side can cross its limit or sell shares the bot does not hold; the exchange is
   long-only. If cancelling any old quote fails (other than 404/409 "already gone"), placement is
   skipped and the ticker backs off, so replacement orders are never stacked next to surviving old
   ones.
For universes of 10+ tickers the engine takes the fast path: one `GET /api/orders/open` read,
cross-ticker cancel batches and cross-ticker place batches of up to 100 items issued in parallel
virtual threads (bounded by the shared 48 rps pacer), and one global 90% bid budget. A full
312-ticker sweep is ~16 cancel-batch + ~19 place-batch calls plus a handful of reads, fitting
inside the 2s cycle budget instead of spending two HTTP calls per ticker sequentially.

7. Tickers are selected oldest-attempt-first (`lastAttemptNanos`), with incomplete books first on
   ties. A ticker that was just processed moves to the back, so a cycle that hits its budget or rate
   limit never starves the same tail of the ticker list. Only 90% of the cash balance is distributed
   as per-ticker bid budgets, leaving a free-cash pool so tickers without resting bids can still
   receive a bid instead of every ticker looping only its own reserved cash.
8. Each ticker has its own `ReentrantLock` (one cycle holds the loop lock), so orders for one book are
   never interleaved.

### Failure handling

- 401 — typed `Unauthorized`; any read, portfolio, cancel or placement path propagates it, the
  cycle is aborted with `WARN reason=unauthorized hint=check_MM_API_KEY` (never the key itself),
  `result=unauthorized`, and no further orders are placed in that cycle.
- 404 / 409 — typed `NotFound` / `Conflict`; the ticker is skipped for the cycle. When cancelling,
  404/409 mean "already gone" and are ignored. (The exchange never answers 409 for a self-crossing
  order — it simply skips the bot's own resting orders — so 409 on `POST` means `INSTRUMENT_DELISTED`
  and on `DELETE` `ORDER_NOT_CANCELLABLE`.)
- 422 — typed `Unprocessable` (`INSUFFICIENT_FUNDS`, `INSUFFICIENT_SHARES`, `IDEMPOTENCY_KEY_REUSED`).
  It is a permanent condition, so the ticker backs off exponentially
  (`min(2^(failures-1), MM_FAILURE_BACKOFF_MAX_SECONDS)`) instead of retrying the full cancel/replace
  every refresh.
- 429 — `Retry-After` (delta-seconds or HTTP-date) is clamped to `MM_MAX_BACKOFF_SECONDS`, the whole
  client enters a backoff window and the cycle is deferred; the rejected call is never retried inline.
  429 counts as reachability, not as a circuit-breaker failure.
- Circuit breaker — after `MM_CIRCUIT_BREAKER_FAILURE_THRESHOLD` consecutive failed logical calls
  within `MM_CIRCUIT_BREAKER_WINDOW_MS` (a successful call resets the streak; one logical call counts
  at most once, however many transport retries it used), the whole client opens for
  `MM_CIRCUIT_BREAKER_COOLDOWN_MS` and all calls fail fast without I/O. After cooldown, one trial
  call is allowed (concurrent calls fail fast while it is in flight): success closes the circuit,
  failure reopens it. This prevents a repeatedly failing exchange from being hammered every cycle.
- 502/503/504 and transport errors — retried once with the exact same `HttpRequest`, so an order
  retry reuses its `Idempotency-Key`, after a jittered exponential delay that respects `Retry-After`.
- Requests are paced client-side to `MM_MAX_REQUESTS_PER_SECOND`; pacing and every call take their
  timeout from the cycle deadline, so a slow exchange ends the cycle instead of stretching it.
- Two replicas quoting with the same key are detected (`foreign_quotes_detected`): the affected ticker
  is skipped and an `ERROR` is logged rather than fighting over the book.
- One `HttpClient` is created per client at startup with connect and per-request timeouts and a
  virtual-thread executor; response bodies are read by a bounded subscriber through a 4 MB limit and
  the whole response including the body is bounded by the cycle deadline (a stalled body times out
  and is cancelled instead of blocking the scheduler).

## Metrics

| Metric | Type | Labels | Meaning |
|---|---|---|---|
| `mm_orders_placed_total` | counter | `side`, `result` (`success`/`error`) | every order placement attempt |
| `mm_fair_price` | gauge | `ticker` | last computed fair price |
| `mm_inventory` | gauge | `ticker` | shares held, from `GET /api/portfolio` |
| `mm_cycle_finished_total` | counter | `result` (`ok`/`rate_limited`/`budget_exhausted`/`unauthorized`/`failed`) | cycle outcomes |
| `mm_quote_failures_total` | counter | `code` | quoting failures by exchange error code |
| `mm_inventory_unavailable_total` | counter | — | portfolio reads that failed |
| `mm_foreign_quotes_total` | counter | — | open orders this instance did not place |

`mm_fair_price` disappears when a ticker is no longer quoted; `mm_inventory` stays, because the bot
still holds the position after it stops quoting.

## Operational constraints

**Exactly one instance may run per exchange player.** The bot owns the player behind `MM_API_KEY`,
and `GET /api/orders` returns every order of that player. Two replicas therefore see each other's
orders, cancel and replace them, and fight over the book forever; they also double the request rate
against the exchange's per-player limit (50 rps for `MARKET_MAKER`). `deploy/docker-compose.yml`
pins `replicas: 1`. Scaling this service requires a shared lease (a row in Postgres or a Redis key)
before the second replica may start the cycle.

## Known deviations / notes

1. **Refilling after fills.** Cancel/replace is triggered by a fair move above the threshold *or* by a
   resting-level mismatch (an order was filled/cancelled/partially filled, or the level size changed).
2. **Empty API key** does not fail startup (per requirements); it logs a warning and the exchange
   answers 401, which aborts the cycle with `reason=unauthorized` (WARN, no stack trace) once per
   cycle.
3. **Structured logging**: ECS JSON on stdout via `logging.structured.format.console=ecs`.

## Build, test, run

```powershell
cd services/market-maker
.\gradlew.bat build --no-daemon     # compiles, runs unit + WireMock tests
.\gradlew.bat bootRun               # needs exchange on :8081
```

Gradle wrapper and toolchain: Gradle 9.2.1, Java 25. Spring Boot 4.0.9.

Docker:

```powershell
docker build -t meme-exchange-market-maker:latest services/market-maker
docker run --rm -p 8093:8093 `
  -e EXCHANGE_URL=http://host.docker.internal:8081 `
  -e MARKET_DATA_URL=http://host.docker.internal:8083 `
  -e MM_API_KEY=change-me-bootstrap-mm-key `
  meme-exchange-market-maker:latest
```

The image runs as the non-root `app` user with `-XX:+UseG1GC -XX:MaxRAMPercentage=75
-XX:InitialRAMPercentage=75 -Xlog:gc:stdout` and no hard-coded `-Xmx`.

### Compose entry

Use the unified stack in `deploy/docker-compose.yml`. It pins one replica and configures the shared market-maker API key.

```powershell
docker compose --env-file deploy/.env -f deploy/docker-compose.yml up -d --build market-maker
```
## Tests

- `QuotingStrategyTest` — calibrated fair-price curve (normal demand near base, velocity-spike
  deadband, viral cap at 6×, fading below base), zero/positive/extreme hype, fixed listing anchor,
  inventory skew, position cap suppressing a side, level generation, price floor, reprice threshold,
  config validation.
- `DeadlineTest` / `RequestPacerTest` — budget shrinking, `Deadline.Exceeded` before a call is sent,
  pacing without real sleeping (fake `TimeSource`).
- `MarketDataClientTest` — `index`/`hype`/`hypeIndex` payload shapes, `velocity` parsing for momentum,
  missing ticker warning, stale samples dropped, non-200 and garbage JSON degrade to "no hype".
- `ExchangeClientWireMockTest` — API key and idempotency headers, order paging (`page=0,1`), 429
  `Retry-After` honoring (seconds and HTTP-date) and backoff cap, 502 retried once, typed
  401/404/409/422 failures, `null` body as a protocol error, order/order-book JSON shapes.
- `QuotingEngineTest` — new instrument gets one bid and one ask, no churn when the plan matches,
  partial fill triggers a refill, fair follows the traded price, position at the cap suppresses bids,
  422 backs the ticker off, portfolio failure keeps the previous inventory,
  `DELISTED`/vanished instrument cancels open orders, foreign quotes stop quoting a ticker, hype
  outage falls back to `hype = 0`.
- `MarketMakerApplicationTest` — the Spring context starts with the scheduler effectively disabled.
