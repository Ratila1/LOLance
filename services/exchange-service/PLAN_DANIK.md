# План разработки — Даник (exchange-service, market-maker, web-ui «Биржа»)

Основание: `docs/LOLance-spec.md` (разделы 2, 3, 3a, 6, 7, 12a, 13–18).

## 0. Зона ответственности

**Сервисы/задачи Даника:**
- `exchange-service` — ядро биржи (игроки/API-ключи, инструменты, стакан и матчинг, балансы/позиции, резервирование, идемпотентность, лимиты, outbox → Kafka, восстановление).
- `market-maker` — служебный бот поверх публичного API exchange/market-data.
- `web-ui`: каркас (shell) + зона «Биржа» (рынок, торговля, стакан/свечи, портфель/заявки, лидерборд, уведомления).

**Что Даник поставляет остальным (контракт первым):**
- День 1: OpenAPI exchange (`contracts/openapi/exchange.yaml`) + заглушки `contracts/stubs/exchange/`.
- День 1: события `trades/orders/players` (records/фикстуры в `contracts`).
- День 1: контракт аутентификации (`X-API-Key`, `/api/me`, формат ключа) и `/admin/players`.
- День 1–2: каркас `web-ui` (роутинг, GraphQL-клиент, codegen, вход по ключу, layout).
- Далее: рабочие виджеты биржи (`PriceBadge`, `TradeWidget`, `OrderBookWidget`, `CandlesWidget`).

**Зависимости (кого ждём / с кем синхронизируемся):**
- Никита: infra compose, Kafka/topics, `contracts` модуль, CI-шаблон, `libs/security-starter`, GraphQL schema/bff.
- Кирилл: `MemeListed/MemeDelisted` (но exchange тестируется фикстурами).
- Ренат: market-data (`/api/hype`, `/api/quotes/stream`, лидерборд/свечи) — для MM и UI; до готовности использовать стабы.
- Даник2: notification API для экрана уведомлений; до готовности — моки.

**Риск по нагрузке (из спеки):** exchange + market-maker + каркас web-ui + зона «Биржа». При нехватке времени: market-maker отдать Даник2, экран «Уведомления» отдать/упростить (решение команды). Приоритет — exchange-контракт и корректность матчинга.

---

## 1. Общие правила (обязательно)

- Деньги — только `long` в minor (`1 minor = 0.01 HYP`), старт `1_000_000` minor. Никаких `double/BigDecimal` в контрактах.
- Тикер: `^[A-Z0-9]{2,8}$`, без `$` в API/событиях.
- Время: ISO-8601 UTC (`Instant`).
- ID: UUID (v7 желательно). Ошибки REST: RFC 9457 `application/problem+json` + `code` + `traceId`.
- Секреты только в env; ключи/API-токены не логировать.
- Никто не ходит в чужую БД. Интеграции только через API/Kafka.
- Контракт меняется только PR в `contracts` с аппрувом потребителя.
- Java 25: records, sealed+pattern switch, virtual threads, ScopedValue; Structured Concurrency (preview) — только где нужно и с `--enable-preview`.

---

## 2. Фаза M0 — Контракты и скелет (блокирует остальных)

**Цель:** остальные могут разрабатывать параллельно без готового exchange.

### 2.1 Контракты exchange (PR в `contracts`)
- [ ] `contracts/openapi/exchange.yaml` — полные пути/схемы из раздела 7.2.
- [ ] DTO/схемы: `Order`, `PlaceOrderRequest`, `Portfolio`, `Position`, `OrderBook`, `Level`, `Instrument`, `TradeView`, `PlayerMe`, `Problem`.
- [ ] Коды ошибок: `VALIDATION`, `UNAUTHORIZED`, `UNKNOWN_TICKER`, `INSTRUMENT_DELISTED`, `INSUFFICIENT_FUNDS`, `INSUFFICIENT_SHARES`, `IDEMPOTENCY_KEY_REUSED`, `ORDER_NOT_FOUND`, `ORDER_NOT_CANCELLABLE`, `RATE_LIMITED`, `SELF_TRADE`.
- [ ] Заголовки: `X-API-Key`, `Idempotency-Key`, `Idempotent-Replayed`, `Retry-After`, `X-RateLimit-*`.

### 2.2 Kafka-события (владение exchange)
- [ ] Уточнить/зафиксировать records в `contracts`: `TradeExecuted`, `OrderPlaced`, `OrderCancelled`, `PlayerRegistered` (+ enums).
- [ ] Фикстуры `contracts/fixtures/events/trade-executed.json`, `order-placed.json`, `order-cancelled.json`, `player-registered.json`.
- [ ] Round-trip тест сериализации (в `contracts`).

### 2.3 Заглушки для потребителей
- [ ] `contracts/stubs/exchange/` (WireMock): `/api/me`, `/api/portfolio`, `/api/orders`, `/api/orderbook/{ticker}`, `/api/instruments`, `/api/trades`, `/internal/reconcile/portfolios`.
- [ ] Пример ответов для `429`, `422`, `409`, idempotent replay.

### 2.4 ADR (черновики, финализировать по мере реализации)
- [ ] ADR: модель резервирования (LIMIT BUY/SELL, MARKET BUY/SELL, возврат излишка).
- [ ] ADR: self-trade policy.
- [ ] ADR: лимитер (алгоритм) и поведение при недоступном Redis (fail-open + local fallback / fail-closed) — заранее, для хаос-дня.
- [ ] ADR: формат/хранение/ротация API-ключей.
- [ ] ADR: восстановление стакана/sequence после рестарта.
- [ ] ADR: формула справедливой цены market-maker (`fair = base * (1 + k * ln(1 + hype/h0))`, параметры).

**DoD M0 (exchange):** OpenAPI+фикстуры+stubs смержены; другие сервисы могут кодить против них.

---

## 3. Фаза M1 — Скелет exchange-service

**Цель:** сервис поднимается, подключается к infra, health/swagger/metrics работают.

- [ ] Spring Boot 4.x (Java 25) модуль `services/exchange-service`, Gradle Kotlin DSL.
- [ ] Зависимости: web (MVC) + virtual threads, security, validation, actuator, prometheus, otel, jOOQ, Flyway, PostgreSQL driver, Redis (Lettuce), Kafka, Testcontainers (test).
- [ ] `application.yml` + профили `local/docker/test`.
- [ ] Конфиг env: `DB_URL/USER/PASSWORD`, `KAFKA_BOOTSTRAP`, `REDIS_HOST/PORT`, `EXCHANGE_URL`, `INTERNAL_TOKEN`, `ADMIN_TOKEN`, `BOOTSTRAP_MM_API_KEY`, `EXCHANGE_RATE_LIMIT_*`.
- [ ] `spring.threads.virtual.enabled=true`, JSON-логи, trace/span в логах.
- [ ] Actuator: health/liveness/readiness/prometheus. Swagger/OpenAPI.
- [ ] SecurityFilterChain по матрице 3a.3 (пока можно с заглушкой verifier/local mode).
- [ ] Dockerfile (слоистый jar/buildpacks), добавление в `deploy/docker-compose.yml`.
- [ ] Базовый `@SpringBootTest` + Testcontainers Postgres/Redis/Kafka smoke.

**DoD M1:** `docker compose up` поднимает exchange; `/actuator/health` зелёный.

---

## 4. Фаза M2-A — Домен и БД (основа корректности)

### 4.1 Flyway миграции
- [ ] `players` (id, display_name, kind, created_at).
- [ ] `api_keys` (key_hash PK, key_prefix, player_id FK, created_at, revoked bool). Хранить только SHA-256.
- [ ] `accounts` (player_id PK, balance_minor, reserved_minor, CHECK >= 0).
- [ ] `instruments` (ticker PK, meme_id unique, status, last_price_minor, total_shares, listed_at).
- [ ] `positions` (player_id, ticker, quantity, reserved_quantity, avg_price_minor, PK(player_id,ticker), CHECK >= 0).
- [ ] `orders` (id PK, player_id, ticker, side, type, quantity, price_minor, filled_quantity, status, seq, created_at, updated_at).
- [ ] `trades` (id PK, ticker, sequence, price_minor, quantity, buyer_id, seller_id, buy_order_id, sell_order_id, kind, executed_at, UNIQUE(ticker,sequence)).
- [ ] `idempotency_keys` (player_id, key, request_hash, order_id, created_at, PK(player_id,key)).
- [ ] `outbox` (id PK, topic, key, event_type, payload jsonb, trace_context, created_at, published_at null).
- [ ] Индексы: orders(player_id,status), orders(ticker,status,seq), trades(ticker,executed_at), outbox(published_at,created_at).

### 4.2 jOOQ/репозитории
- [ ] Настроить генерацию jOOQ (или ручные запросы — но единообразно).
- [ ] Репозитории: players/api_keys/accounts/instruments/positions/orders/trades/idempotency/outbox.
- [ ] Транзакционные границы через Spring `@Transactional` только в сервисном слое (не в контроллере).

**DoD:** миграции применяются; тесты на constraints (нельзя отрицательный баланс).

---

## 5. Фаза M2-B — Игроки, ключи, безопасность

### 5.1 Модель API-ключей
- [ ] Формат: `lol_<env>_<32 random bytes base64url>`, генерация `SecureRandom`.
- [ ] Хранить только `SHA-256(key)` + `key_prefix` (первые 8 символов). Сам ключ не логировать/не сохранять.
- [ ] Выдача только один раз в ответе `POST /admin/players`.

### 5.2 Эндпоинты
- [ ] `POST /admin/players` — создать игрока `{displayName, kind}`, создать account с `initialBalanceMinor=1_000_000` (для HUMAN/BOT; MM — см. bootstrap), сгенерировать ключ, записать outbox `PlayerRegistered`. Ответ `201 {playerId, apiKey}`.
- [ ] `POST /admin/players/{playerId}/rotate-key` — новый ключ, старый `revoked=true`. Ответ `200 {apiKey}`.
- [ ] `GET /api/me` — по `PlayerPrincipal` вернуть `{playerId, displayName, kind}`.

### 5.3 Security интеграция
- [ ] Режим `local` verifier в exchange (поиск по hash в БД). Для остальных сервисов — introspect в `/api/me` (это задача Никиты/потребителей, но контракт наш).
- [ ] `X-Admin-Token` для `/admin/**`, `X-Internal-Token` для `/internal/**`.
- [ ] Stateless, CSRF off, 401/403 через `problem+json`.
- [ ] IDOR: `playerId` только из `SecurityContext`, не из запроса.

### 5.4 Тесты безопасности
- [ ] 401 без/неверный/отозванный ключ.
- [ ] 403 игроком на `/admin/**` и `/internal/**`.
- [ ] Ключ не пишется в логи.
- [ ] Ротация: старый ключ не работает, новый работает.

**DoD:** бот/сервис может получить ключ и пройти аутентификацию.

---

## 6. Фаза M2-C — Инструменты и листинг (срез A)

### 6.1 Модель инструмента
- [ ] `Instrument` entity/table: `TRADING`/`DELISTED`, `totalShares=10000`, `lastPriceMinor=initialPriceMinor`.

### 6.2 Kafka consumer `memes`
- [ ] Consumer group `exchange-service`, manual ack, обработка `event-type`.
- [ ] Игнорировать незнакомые `event-type` (не DLT).
- [ ] `MemeListed` (идемпотентно по `memeId`/`ticker`):
  - создать instrument (`initialPriceMinor` из события, default 1000).
  - завести/найти market-maker игрока (bootstrap).
  - начислить MM позицию 10_000 акций тикера.
  - (опционально) записать audit-событие/лог.
- [ ] `MemeDelisted` — см. фазу 9 (делистинг).

### 6.3 REST
- [ ] `GET /api/instruments` (список, пагинация/фильтр по статусу при необходимости).
- [ ] `GET /api/instruments/{ticker}`.
- [ ] `404 UNKNOWN_TICKER` для неизвестного тикера.

### 6.4 Тесты
- [ ] Фикстура `MemeListed` → инструмент создан, MM получил 10k акций.
- [ ] Повтор `MemeListed` (тот же eventId/memeId) — без дубля инструмента/акций.
- [ ] Незнакомый event-type не ломает consumer.

**DoD срез A (часть exchange):** exchange заводит инструмент по событию из Kafka.

---

## 7. Фаза M2-D — Ядро матчинга (самая критичная)

### 7.1 Модель команд и исполнителя
- [ ] `sealed interface OrderCommand permits PlaceLimit, PlaceMarket, Cancel {}`.
- [ ] Executor/актер на тикер: один поток (virtual thread не обязателен внутри, важна сериализация) + очередь команд.
- [ ] Все операции по тикеру сериализуются через исполнителя: place, cancel, delist, market-order.
- [ ] Контекст игрока передавать как параметр команды + `ScopedValue` где уместно (не `ThreadLocal`).
- [ ] Для результата — `OrderCommandResult`/`MatchResult` (records/sealed).

### 7.2 Структура стакана
- [ ] Bids: price desc, time asc. Asks: price asc, time asc.
- [ ] Хранение уровней по цене + FIFO очереди заказов внутри уровня.
- [ ] `OrderBook` snapshot top-N агрегированный по цене.
- [ ] Последняя цена (`lastPriceMinor`) обновляется на сделке MATCH.

### 7.3 Правила матчинга
- [ ] Цена сделки = цена resting order.
- [ ] LIMIT: матчить сколько можно, остаток остаётся в стакане (`OPEN`/`PARTIALLY_FILLED`).
- [ ] MARKET: матчить по лучшим ценам; остаток отменяется (`CANCELLED`, reason `MARKET_REMAINDER`); если встречных нет — `REJECTED`, 0 сделок, HTTP 201 с order.status=REJECTED.
- [ ] Self-trade защита (по ADR): не матчить свой ордер о свой; выбранную политику реализовать консистентно (отмена resting или skip+продолжение) и покрыть тестом.
- [ ] Делистнутый инструмент: `409 INSTRUMENT_DELISTED`.

### 7.4 Резервирование (атомарно с проверкой)
- [ ] BUY LIMIT: резерв `qty * priceMinor` с available balance.
- [ ] SELL LIMIT/MARKET: резерв `qty` акций (short-sell запрещён).
- [ ] BUY MARKET: резервировать деньги под худшее исполнимое по текущему стакану (по ADR); после матчинга вернуть неиспользованный резерв.
- [ ] При исполнении BUY по цене лучше лимита — вернуть разницу резерва.
- [ ] При отмене/остатке MARKET — освободить резерв.
- [ ] Проверка баланса/позиции и резерв — в одной DB-транзакции с созданием/обновлением заказа.
- [ ] Доп. защита: CHECK constraints в БД.

### 7.5 Транзакция сделки
В одной транзакции Postgres:
- [ ] вставить `trades` (sequence монотонный в рамках тикера);
- [ ] обновить balances/accounts покупателя/продавца;
- [ ] обновить positions обеих сторон (avg price для покупателя);
- [ ] обновить orders (filledQuantity/status/updatedAt);
- [ ] записать `TradeExecuted` в outbox;
- [ ] записать `OrderPlaced`/`OrderCancelled` в outbox при необходимости.
- [ ] Сохранить `trace_context` в outbox (для сквозного трейса).

### 7.6 Unit/Property тесты (критерий оценки)
- [ ] Частичное исполнение.
- [ ] Приоритет цена-время.
- [ ] Отмена открытой заявки освобождает резерв.
- [ ] MARKET без встречных заявок → REJECTED, без сделок.
- [ ] MARKET остаток → cancel remainder.
- [ ] Self-trade.
- [ ] BUY LIMIT по лучшей цене возвращает излишек.
- [ ] Инвариант (jqwik/property): деньги и акции не появляются/не исчезают при любой последовательности команд.
- [ ] Инвариант: сумма `balance_minor + reserved_minor` по системе (без SYSTEM особенностей) сходится.

**DoD:** матчер детерминирован, покрыт юнитами, не допускает двойной траты.

---

## 8. Фаза M2-E — REST API exchange

### 8.1 Orders
- [ ] `POST /api/orders` (обязателен `Idempotency-Key`).
  - Валидация: ticker/side/type/quantity/priceMinor правила из 7.2.
  - Лимитер до тяжёлой логики? Нет: сначала auth, потом rate limit, потом обработка.
  - Идемпотентность: `(player_id, key)` уникально; hash тела.
  - Новый ключ → создать заявку+матчинг синхронно → 201.
  - Тот же ключ+тело → 200 + тот же order + `Idempotent-Replayed: true`.
  - Тот же ключ+другое тело → 422 `IDEMPOTENCY_KEY_REUSED`.
  - Нет ключа → 400 `VALIDATION`.
- [ ] `DELETE /api/orders/{orderId}` — только своя OPEN/PARTIALLY_FILLED; иначе 404/409.
- [ ] `GET /api/orders` — фильтр `status`, `ticker`, пагинация.
- [ ] `GET /api/orders/{orderId}` — только своя.

### 8.2 Portfolio / market data reads
- [ ] `GET /api/portfolio` — balance/reserved/positions.
- [ ] ★ `GET /api/portfolio?enrich=true` (Structured Concurrency, preview): параллельно подтянуть last price из market-data и meme data из meme-service; при ошибке одного — отменить остальные; дефолт false. BFF не использует.
- [ ] `GET /api/orderbook/{ticker}?depth=10`.
- [ ] `GET /api/trades?ticker=&mine=true&page=&size=`.

### 8.3 Internal
- [ ] `GET /internal/reconcile/portfolios` — снимок балансов/позиций всех игроков (для market-data reconcile), защищён `X-Internal-Token`.

### 8.4 Ошибки/контракт
- [ ] Единый `@ControllerAdvice` → `application/problem+json` (`type,title,status,code,detail,traceId`).
- [ ] Не отдавать stacktrace/внутренности.
- [ ] Валидация через Bean Validation (`@Valid`).

### 8.5 Тесты
- [ ] WebMvc/интеграционные тесты на все endpoint'ы.
- [ ] Идемпотентность: повтор = тот же результат, без двойного списания.
- [ ] 100 параллельных заявок на один баланс → ровно 1 успешная (остальные INSUFFICIENT_FUNDS).
- [ ] Отмена чужого заказа → 404.

**DoD:** REST совпадает с OpenAPI; основные негативные кейсы закрыты.

---

## 9. Фаза M2-F — Outbox, Kafka публикация, восстановление

### 9.1 Outbox
- [ ] При любой бизнес-операции (place/cancel/match/register/delist) писать события в `outbox` в той же DB-транзакции.
- [ ] Поля: topic, key=ticker/playerId, event_type, payload JSON, trace_context, created_at.

### 9.2 Publisher
- [ ] Отдельный publisher-поток/шедулер: читает `published_at is null` батчами `FOR UPDATE SKIP LOCKED`.
- [ ] Публикует в Kafka с key=ticker (или playerId для players), headers: `event-type`, `schema-version`, `traceparent` (из `trace_context`).
- [ ] После успеха помечает `published_at`.
- [ ] Порядок по тикеру сохраняется.
- [ ] При недоступной Kafka: не терять, не падать, ретраить; метрика pending растёт.

### 9.3 Восстановление после рестарта
- [ ] При старте загрузить инструменты.
- [ ] Для каждого TRADING тикера восстановить открытые заявки (`OPEN/PARTIALLY_FILLED`) по `seq`.
- [ ] Пересобрать in-memory стакан.
- [ ] Восстановить sequence сделок по тикеру.
- [ ] Продолжить публикацию outbox.

### 9.4 Тесты
- [ ] Kafka down 2 мин (Testcontainers pause/stop): заявки создаются, outbox растёт, после подъёма события доставлены.
- [ ] Перезапуск exchange посреди торгов: стакан и балансы корректны.
- [ ] Дублик публикации безопасен для потребителей (eventId уникален; потребители идемпотентны — но наша сторона тоже не теряет порядок).

**DoD:** нет потери событий между DB и Kafka; рестарт безопасен.

---

## 10. Фаза M2-G — Делистинг (срез D, часть exchange)

- [ ] Обработать `MemeDelisted` в executor тикера (сериализованно).
- [ ] Остановить приём новых заявок по тикеру (`409 INSTRUMENT_DELISTED`).
- [ ] Отменить все открытые заявки: `OrderCancelled reason=DELISTED`, освободить резервы, события в outbox.
- [ ] По каждой позиции создать `TradeExecuted kind=DELISTING_SETTLEMENT`, `buyerId=SYSTEM`, `sellerId=player`, `priceMinor=lastPriceMinor` (или цена листинга по правилу), `buyOrderId/sellOrderId=null` для SYSTEM стороны (как в спеки).
- [ ] Обновить balances/positions игрока (акции ушли, деньги пришли).
- [ ] Инструмент → `DELISTED`.
- [ ] Идемпотентность по событию delist.

Тесты:
- [ ] После делистинга открытых заявок нет, позиции закрыты, баланс увеличен корректно.
- [ ] Повторный `MemeDelisted` не создаёт двойных settlement.
- [ ] Лидерборд/portfolio reconciliation может восстановиться из trades (`SYSTEM` не в лидерборде).

**DoD:** срез D работает на фикстурах.

---

## 11. Фаза M2-H — Rate limiting и устойчивость

- [ ] Redis token bucket/sliding window по `playerId` (после auth).
- [ ] Лимит: 10 rps обычный, 50 rps для `MARKET_MAKER` (конфиг).
- [ ] 429 + `Retry-After` (целое >=1) + `code=RATE_LIMITED` + `X-RateLimit-Limit/Remaining`.
- [ ] Считать `POST /api/orders` и `DELETE /api/orders/*`.
- [ ] Поведение при Redis down зафиксировать в ADR и реализовать (рекомендация спеки: fail-open + локальный in-memory fallback).
- [ ] Метрика `exchange_rate_limited_total`.

Тесты:
- [ ] Спамер получает 429, нормальный игрок не страдает.
- [ ] 100 параллельных запросов без валидного ключа → 401, не доходят до лимитера/стакана.
- [ ] Redis down сценарий по ADR.

---

## 12. Фаза M3 — Наблюдаемость и эксплуатация exchange

### 12.1 Метрики
- [ ] `exchange_orders_total{type,side,result}`.
- [ ] `exchange_match_duration_seconds{ticker}` (histogram).
- [ ] `exchange_orderbook_depth{ticker,side}`.
- [ ] `exchange_outbox_pending`.
- [ ] `exchange_outbox_publish_lag_seconds`.
- [ ] `exchange_rate_limited_total`.
- [ ] `exchange_idempotent_replays_total`.
- [ ] `security_auth_failures_total{reason}` (из starter/локально).
- [ ] Стандартные JVM/HTTP/Hikari/Kafka.

### 12.2 Трейсинг/логи
- [ ] OTel OTLP export в collector.
- [ ] Kafka producer/consumer observation enabled.
- [ ] traceparent сохраняется в outbox и восстанавливается publisher'ом.
- [ ] JSON-логи с `trace_id/span_id`, бизнес-поля `ticker,orderId,playerId` (без ключа).
- [ ] MDC cleanup.

### 12.3 Алерты/дашборд (совместно с Никитой)
- [ ] Панель exchange: rate orders/trades, p50/p95/p99 match, 4xx/5xx, outbox pending/lag, rate-limited, auth failures.
- [ ] Проверить алерт на рост outbox и p99 матчинга.

---

## 13. Фаза M4 — Market-maker (отдельный сервис)

**Важно:** MM работает только через публичный API exchange/market-data, как обычный бот (без доступа к БД/Kafka).

### 13.1 Скелет
- [ ] Модуль `services/market-maker` (Spring Boot или лёгкое Java-приложение; virtual threads).
- [ ] Конфиг env: `EXCHANGE_URL`, `MARKET_DATA_URL`, `MM_API_KEY`, `MM_REFRESH_MS`, `MM_SPREAD_MINOR`, `MM_LEVELS`, `MM_LEVEL_SIZE`, параметры fair-price (`MM_FAIR_K`, `MM_FAIR_H0`).
- [ ] Dockerfile + compose entry.

### 13.2 Интеграции
- [ ] Exchange client: `GET /api/instruments`, `GET /api/orderbook/{ticker}`, `POST/DELETE /api/orders`.
- [ ] Market-data client: `GET /api/hype?tickers=...&window=5m` (или SSE `/api/quotes/stream` для цен/хайпа — по выбранной модели).
- [ ] Обработка 401/404/409/422/429 по `Retry-After`.

### 13.3 Стратегия котирования
- [ ] Получить список TRADING инструментов.
- [ ] Для каждого тикера получить `basePrice` (из instrument/listing), `hype`, `lastPrice`, свой текущий стакан.
- [ ] Считать fair price: `fair = base * (1 + k * ln(1 + hype/h0))` (параметры в конфиге, формула зафиксирована в ADR).
- [ ] Выставлять N уровней BUY ниже fair и SELL выше fair с шагом `spread`.
- [ ] Переставлять заявки только если fair сдвинулась больше порога (чтобы не спамить).
- [ ] Уважать лимит 50 rps (MM key kind) + backoff на 429.
- [ ] На каждом запросе новый `Idempotency-Key`; при таймауте повтор — тот же ключ.
- [ ] Делистинг/исчезновение тикера → прекратить котирование, отменить свои открытые заявки (если есть).

### 13.4 Наблюдаемость MM
- [ ] Метрики: `mm_orders_placed_total`, `mm_fair_price{ticker}`, `mm_inventory{ticker}`.
- [ ] Логи с ticker/reason, без ключа.

### 13.5 Тесты
- [ ] Unit: расчёт fair price, генерация уровней, решение о перестановке.
- [ ] WireMock интеграция: exchange+market-data stubs, корректная реакция на 429/409/404.
- [ ] Smoke: при появлении инструмента MM выставляет bid/ask.

**DoD:** MM обеспечивает ликвидность на демо-тикере, не нарушает rate limit.

---

## 14. Фаза M5 — web-ui каркас + зона «Биржа» (в конце)

Порядок: сначала каркас (нужен Кириллу), потом биржевые экраны.

### 14.1 M5.1 Каркас (1–2 дня)
- [ ] Vite + React + TypeScript в `services/web-ui`.
- [ ] GraphQL client (urql/Apollo) + `graphql-ws` для subscriptions.
- [ ] `graphql-codegen` из `contracts/graphql/schema.graphqls`.
- [ ] Роутинг, layout, навигация.
- [ ] Экран входа: API key, проверка `me`, logout.
- [ ] Хранение ключа в `localStorage`; заголовок `X-API-Key` на HTTP и `connection_init` на WS.
- [ ] Общая обработка ошибок: `UNAUTHORIZED` → logout; `RATE_LIMITED` (retryAfterSeconds); `SOURCE_UNAVAILABLE` → partial UI.
- [ ] Форматирование денег (`minor/100`, 2 знака), never float to server.
- [ ] `nginx.conf` reverse proxy: `/graphql` → `graphql-bff:8080` (+ websocket upgrade), `/images/` → `meme-source:8091/images/`.
- [ ] Dockerfile multi-stage (node build → nginx).
- [ ] CI job: `npm ci && npm run codegen && npm run build && npm test`.
- [ ] `VITE_USE_MOCKS=true` режим на фикстурах/stubs.

### 14.2 M5.2 Зона «Биржа» (`src/features/exchange`)
- [ ] `PriceBadge ticker` (цена + изменение, live).
- [ ] `TradeWidget ticker` (BUY/SELL, LIMIT/MARKET, qty, price, max buy hint, confirm).
- [ ] `OrderBookWidget ticker` (depth 10).
- [ ] `CandlesWidget ticker` (1m/5m/1h).
- [ ] Страница `/market`: таблица инструментов, сортировка, top movers, live prices.
- [ ] Торговая колонка `/meme/:ticker` (совместно с Кириллом: он владеет контентом слева).
- [ ] `/portfolio`: баланс, reserved, позиции, P&L, открытые заявки, отмена.
- [ ] `/leaderboard`: топ игроков, обновление 2–5 с, подсветка «я».
- [ ] `/notifications`: статус Telegram/link code, список подписок, создание/удаление.
- [ ] Все данные только через GraphQL BFF.

### 14.3 M5.3 Клиентские контракты/UX
- [ ] `Idempotency-Key = crypto.randomUUID()` на каждый submit; при сетевом retry — тот же ключ.
- [ ] 429: блок кнопки на `retryAfterSeconds`, таймер, без автоповтора.
- [ ] `INSUFFICIENT_FUNDS/SHARES`, `INSTRUMENT_DELISTED` — человекочитаемая ошибка у формы.
- [ ] WS reconnect с backoff; индикатор «нет связи» при потере >10s; после reconnect refetch snapshot.
- [ ] Делистинг: форма disabled, статус «снят с торгов».
- [ ] Partial response: рисовать доступное, недоступный блок — placeholder.
- [ ] Зритель без ключа: read-only режим (лента/рынок/лидерборд), торговля/портфель просят вход.

### 14.4 M5.4 Тесты UI
- [ ] Vitest: форматирование денег, валидация формы, idempotency key lifecycle, 429 timer/block.
- [ ] Playwright smoke (★): вход → рынок → заявка → портфель → лидерборд.

**DoD UI (Даник):** каркас готов для Кирилла; биржевые экраны работают на живом стенде; ошибки 429/partial/WS/dislisting обработаны.

---

## 15. Хаос-день / надёжность (обязанность Даника для exchange/MM)

- [ ] Скрипт/сценарий: Kafka down 2 мин → outbox накапливает → после старта всё доехало, `sequence` без дыр.
- [ ] Скрипт/сценарий: restart exchange посреди торгов → стакан восстановлен, reconcile diff = 0.
- [ ] Скрипт/сценарий: 1000 rps бот → 429 + Retry-After, p99 матчинга в норме.
- [ ] Скрипт/сценарий: Redis down → поведение по ADR.
- [ ] Postmortem шаблон в `docs/postmortems/` при любом инциденте.

---

## 16. Риски и как снижать

| Риск | Влияние | Митигирующее действие |
|---|---|---|
| Сложность матчинга/резервов | двойная трата, неверный баланс | один executor на тикер, DB tx + CHECK, property tests |
| Потеря Kafka событий | рассинхрон сервисов | transactional outbox + trace_context |
| Нет infra/contracts вовремя | блокировка | day-1 контракты/стабы/фикстуры, локальные Testcontainers |
| Перегруз по UI+MM | недоделка | приоритет: exchange correctness > MM > UI каркас > UI фичи |
| Redis down в хаос-день | 429/доступность | ADR заранее + fallback |
| Изменение контрактов | поломка интеграции | только PR в contracts + аппрув потребителя |

---

## 17. Definition of Done (личный чеклист Даника)

- [ ] `contracts/openapi/exchange.yaml` и фикстуры событий актуальны.
- [ ] Exchange endpoints работают по контракту, ошибки в `problem+json`.
- [ ] Матчинг: price-time, partial, market remainder, cancel, self-trade по ADR.
- [ ] Идемпотентность и анти-double-spend подтверждены тестами.
- [ ] Outbox + восстановление после рестарта подтверждены.
- [ ] Делистинг закрывает позиции через `DELISTING_SETTLEMENT`.
- [ ] Метрики/логи/трейсы/дашборд есть.
- [ ] Security по матрице 3a.3, тесты 401/403/IDOR.
- [ ] `docker compose` поднимает exchange и market-maker.
- [ ] MM котирует через публичный API и уважает 429.
- [ ] Web-ui каркас готов; биржевая зона работает на живом стенде.
- [ ] ADR по ключевым решениям в `docs/adr/`.
- [ ] Хаос-сценарии exchange пройдены.

---

## 18. Предлагаемый порядок выполнения (практический)

1. **День 1:** OpenAPI/фикстуры/стабы exchange + согласование контрактов.
2. **День 1–2:** каркас exchange + Flyway + security local verifier + `/admin/players`, `/api/me`.
3. **День 2–3:** instruments + Kafka consumer `MemeListed` (фикстуры).
4. **День 3–6:** матчинг, резервирование, orders/portfolio/orderbook, unit+property tests.
5. **День 5–7:** outbox publisher, idempotency, rate limit, метрики/трейсы.
6. **День 7–8:** delisting + restart recovery + reconcile endpoint.
7. **День 8–9:** market-maker.
8. **Параллельно с 2–4 / после стабилизации API:** web-ui каркас, затем биржевые экраны.
9. **Перед хаос-днём:** прогон chaos scripts, дашборд, постмортемы.

> Если времени мало: режем в порядке `UI фичи -> MM polish -> enrich endpoint`, но **не режем** корректность матчинга, outbox, idempotency и security.
