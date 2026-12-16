# market-maker

Service bot that provides liquidity on the LOLance meme exchange. It is a normal exchange player:
the only integration points are the public REST APIs of `exchange-service` and
`market-data-service` (spec §7.10, PLAN_DANIK §13). No database, no Kafka.

```
GET    exchange     /api/instruments                        -> what to quote (TRADING only)
GET    exchange     /api/orders?status=OPEN&size=100&page=N  -> own resting orders (paginated)
GET    exchange     /api/portfolio                          -> authoritative position per ticker
GET    market-data  /api/hype?tickers=A,B&window=5m
GET    exchange     /api/orderbook/{ticker}                 -> last price, anchors the fair price
POST   exchange     /api/orders                             (X-API-Key + Idempotency-Key)
DELETE exchange     /api/orders/{orderId}
```

## Configuration

Everything is env-first; defaults are in `src/main/resources/application.yml`.

| Variable | Default | Meaning |
|---|---|---|
| `EXCHANGE_URL` | `http://localhost:8081` | exchange-service base URL |
| `MARKET_DATA_URL` | `http://localhost:8083` | market-data-service base URL |
| `MM_API_KEY` | empty | market-maker API key, must equal exchange `BOOTSTRAP_MM_API_KEY`. Empty key is logged as a warning at startup, all authenticated calls then fail with 401 |
| `MM_REFRESH_MS` | `5000` | refresh loop period (fixed delay) |
| `MM_INITIAL_DELAY_MS` | `1000` | delay before the first cycle |
| `MM_SPREAD_MINOR` | `1` | distance between levels, minor units |
| `MM_LEVELS` | `3` | BUY levels and SELL levels per ticker |
| `MM_LEVEL_SIZE` | `100` | quantity of each level |
| `MM_FAIR_K` | `0.5` | fair-price formula `k` |
| `MM_FAIR_H0` | `10.0` | fair-price formula `h0` |
| `MM_REPRICE_THRESHOLD_MINOR` | `1` | minimum fair-price move that triggers cancel/replace |
| `MM_SKEW_STRENGTH` | `0.2` | maximum relative fair-price shift caused by inventory, `0..1` (0 disables the skew) |
| `MM_MAX_POSITION_PER_TICKER` | `20000` | position limit per ticker, shares; the side that would grow the position past it is not quoted (`0` = unlimited) |
| `MM_HYPE_WINDOW` | `5m` | hype window passed to market-data |
| `MM_HYPE_MAX_AGE_SECONDS` | `600` | hype samples older than this are ignored (quoted at the base price) |
| `MM_CYCLE_BUDGET_MS` | `2000` | wall-clock budget for one whole cycle |
| `MM_CONNECT_TIMEOUT_MS` | `1000` | HTTP connect timeout |
| `MM_REQUEST_TIMEOUT_MS` | `2000` | per-request timeout (capped further by the cycle budget) |
| `MM_MAX_BACKOFF_SECONDS` | `30` | cap applied to `Retry-After` and to the retry backoff |
| `MM_MAX_REQUESTS_PER_SECOND` | `40` | client-side request pacing, below the exchange's 50 rps limit for `MARKET_MAKER` |
| `MM_FAILURE_BACKOFF_MAX_SECONDS` | `60` | cap of the per-ticker exponential backoff after a failed reprice |
| `SERVER_PORT` | `8093` | HTTP port (actuator only) |
| `MM_LOG_LEVEL` | `INFO` | logger level for `io.lolance.marketmaker` |

Actuator: `/actuator/health`, `/actuator/health/liveness`, `/actuator/health/readiness`,
`/actuator/prometheus`. Logs are JSON (ECS) and never contain the API key.

## Quoting model (ADR-0004 §3–4)

```
base = last traded price from /api/orderbook (fallback: instrument lastPrice, then listing price)
fair = base * (1 + k * ln(1 + hype / h0))          // rounded to whole minor units, min 1
fair = fair - round(fair * skew * position / maxPosition)   // inventory skew, clamped to ±skew
bids = fair - spread * (i + 1), i = 0..N-1         // skipped when price <= 0 or position at +cap
asks = fair + spread * (i + 1), i = 0..N-1         // skipped when price <= 0 or position at -cap
```

Anchoring `base` to the traded price rather than to the listing price is what keeps the bot from
advertising bids far above (or asks far below) the market and being picked off: with a listing price
of 120 and a market of 60, a listing-anchored bot sells its whole inventory at ~2× the market price
and never recovers it.

One cycle (all calls share one budget, `MM_CYCLE_BUDGET_MS`):

1. `GET /api/instruments`; only `TRADING` instruments with a usable base price are quoted.
2. `GET /api/orders` is paged (`status=OPEN` and `status=PARTIALLY_FILLED`, `size=100`, `page=0,1,…`)
   until a short page comes back. A single page is not enough: the exchange caps `size` at 100 and
   returns no total, so with 17+ quoted tickers one page hides part of the book and the bot would
   place duplicate orders next to the invisible ones.
3. `GET /api/portfolio` supplies the position per ticker. It is the only inventory source; when it is
   unavailable the previous values are kept (the inventory gauges then go stale on purpose, and
   `mm_inventory_unavailable_total` counts it) instead of being replaced by a net-filled
   approximation that is off by orders of magnitude.
4. Hype for all quoted tickers in one batch request. Samples older than `MM_HYPE_MAX_AGE_SECONDS` are
   dropped and logged per ticker, as is a ticker missing from the response. If market-data fails,
   `hype = 0` (`fair = base`) and one `WARN reason=hype_unavailable` is logged per cycle.
5. Tickers that disappeared or became non-`TRADING` are dropped: their own open orders are cancelled,
   their fair-price gauge is removed, quoting stops. This also works after a restart, because the
   cancellation set is derived from the bot's own resting orders, not only from in-memory state.
6. A resting level is considered in sync only when it is **unfilled** and its quantity equals
   `MM_LEVEL_SIZE`, so a partial fill is topped up and a changed level size is applied. Otherwise the
   ticker's own orders are cancelled and the plan is placed: `N` LIMIT BUY below fair and `N` LIMIT
   SELL above fair, one fresh `Idempotency-Key` (UUID) per new order, stopping at the first error and
   recording what actually rests. An unchanged fair with matching resting orders causes no
   `POST`/`DELETE` traffic at all.
7. Each cycle starts at a different ticker (round-robin offset), so a cycle that runs out of budget or
   rate limit does not starve the same tail of the ticker list every time.
8. Each ticker has its own `ReentrantLock` (one cycle holds the loop lock), so orders for one book are
   never interleaved.

### Failure handling

- 401 — typed `Unauthorized`, cycle aborted, `reason=unauthorized hint=check_MM_API_KEY`, no key logged.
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
- 502/503/504 and transport errors — retried once with the exact same `HttpRequest`, so an order
  retry reuses its `Idempotency-Key`, after a jittered exponential delay that respects `Retry-After`.
- Requests are paced client-side to `MM_MAX_REQUESTS_PER_SECOND`; pacing and every call take their
  timeout from the cycle deadline, so a slow exchange ends the cycle instead of stretching it.
- Two replicas quoting with the same key are detected (`foreign_quotes_detected`): the affected ticker
  is skipped and an `ERROR` is logged rather than fighting over the book.
- One `HttpClient` is created per client at startup with connect and per-request timeouts and a
  virtual-thread executor; response bodies are read through a 4 MB limit.

## Metrics

| Metric | Type | Labels | Meaning |
|---|---|---|---|
| `mm_orders_placed_total` | counter | `side`, `result` (`success`/`error`) | every order placement attempt |
| `mm_fair_price` | gauge | `ticker` | last computed fair price |
| `mm_inventory` | gauge | `ticker` | shares held, from `GET /api/portfolio` |
| `mm_cycle_finished_total` | counter | `result` (`ok`/`rate_limited`/`budget_exhausted`/`failed`) | cycle outcomes |
| `mm_quote_failures_total` | counter | `code` | quoting failures by exchange error code |
| `mm_inventory_unavailable_total` | counter | — | portfolio reads that failed |
| `mm_foreign_quotes_total` | counter | — | open orders this instance did not place |

`mm_fair_price` disappears when a ticker is no longer quoted; `mm_inventory` stays, because the bot
still holds the position after it stops quoting.

## Operational constraints

**Exactly one instance may run per exchange player.** The bot owns the player behind `MM_API_KEY`,
and `GET /api/orders` returns every order of that player. Two replicas therefore see each other's
orders, cancel and replace them, and fight over the book forever; they also double the request rate
against the exchange's per-player limit (50 rps for `MARKET_MAKER`). `deploy/docker-compose.market-maker.yml`
pins `replicas: 1`. Scaling this service requires a shared lease (a row in Postgres or a Redis key)
before the second replica may start the cycle.

## Known deviations / notes

1. **Base price.** ADR-0004 fixes `base` to the listing price (`initialPriceMinor`). The traded price
   is used instead, with the listing price as a fallback, because a listing-anchored fair price is
   systematically picked off once the market moves (see "Quoting model").
2. **Refilling after fills.** Cancel/replace is triggered by a fair move above the threshold *or* by a
   resting-level mismatch (an order was filled/cancelled/partially filled, or the level size changed).
3. **Empty API key** does not fail startup (per requirements); it logs a warning and the exchange
   answers 401, which is logged once per cycle.
4. **Structured logging**: ECS JSON on stdout via `logging.structured.format.console=ecs`.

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

`deploy/docker-compose.yml` is owned by the infra task, so the service is added by an overlay file
(`deploy/docker-compose.market-maker.yml`):

```powershell
docker compose -f deploy/docker-compose.yml -f deploy/docker-compose.market-maker.yml up -d market-maker
```

The overlay sets only the values that differ from `application.yml` (URLs and `MM_API_KEY`), pins
`replicas: 1`, adds a readiness healthcheck, resource limits and `restart: unless-stopped`.

## Tests

- `QuotingStrategyTest` — fair-price formula (zero/positive/extreme hype), traded price preferred over
  the listing price, inventory skew, position cap suppressing a side, level generation, price floor,
  reprice threshold, config validation.
- `DeadlineTest` / `RequestPacerTest` — budget shrinking, `Deadline.Exceeded` before a call is sent,
  pacing without real sleeping (fake `TimeSource`).
- `MarketDataClientTest` — `index`/`hype`/`hypeIndex` payload shapes, missing ticker warning, stale
  samples dropped, non-200 and garbage JSON degrade to "no hype".
- `ExchangeClientWireMockTest` — API key and idempotency headers, order paging (`page=0,1`), 429
  `Retry-After` honoring (seconds and HTTP-date) and backoff cap, 502 retried once, typed
  401/404/409/422 failures, `null` body as a protocol error, order/order-book JSON shapes.
- `QuotingEngineTest` — new instrument gets one bid and one ask, no churn when the plan matches,
  partial fill triggers a refill, fair follows the traded price, position at the cap suppresses bids,
  422 backs the ticker off, portfolio failure keeps the previous inventory,
  `DELISTED`/vanished instrument cancels open orders, foreign quotes stop quoting a ticker, hype
  outage falls back to `hype = 0`.
- `MarketMakerApplicationTest` — the Spring context starts with the scheduler effectively disabled.
