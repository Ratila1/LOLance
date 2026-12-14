# Exchange-service: что доделать по спеке

> Источники: `docs/LOLance-spec.md` §7, `services/exchange-service/PLAN_DANIK.md` (M0–M5).
> Сверка выполнена 2026-12-14. **Review-фиксы сюда не входят** (см. `review.md` / `FIX_PLAN.md`) —
> здесь только то, что по спеке ещё не написано. Пункты идут в рекомендуемом порядке выполнения.

## Уже написано (для контекста)

Ядро §7.2: эндпоинты orders/portfolio/orderbook/instruments/trades/me/admin/reconcile, матчинг с резервами,
идемпотентность, Flyway V1–V3, consumer `memes` (`MemeListed`/`MemeDelisted`), outbox-публикатор с DLT
и `trace_context`, rate-limit Redis+fallback, часть метрик, jOOQ-репозитории, интеграционные тесты.

---

## Группа 1. Контрактные мелочи и деплой (быстро, делать первыми)

### 1.1 Путь reconcile привести к контракту
- **Спека:** §7.2 — `GET /internal/reconcile/portfolios`.
- **Сейчас:** `GET /api/internal/reconcile/portfolios` (`ExchangeController.java:124`), SecurityConfig матчит `/api/internal/**`.
- **Сделать:**
  1. Выбрать канонический путь (по спеке — без `/api`).
  2. Поправить `@GetMapping`, matcher в `SecurityConfig`, `contracts/openapi/exchange.yaml`, WireMock-заглушку, тест.
- **Приёмка:** путь из OpenAPI отвечает 200 по `X-Internal-Token`, старый путь не висит в контракте.

### 1.2 Bootstrap market-maker при старте (§7.6)
- **Спека:** при старте exchange создаётся игрок `kind=MARKET_MAKER` с ключом из `BOOTSTRAP_MM_API_KEY`
  и балансом `100_000_000` minor, если его ещё нет.
- **Сейчас:** свойство есть (`application.yml:71`), Java-кода, читающего его, нет; MM заводится лениво
  в `MemeEventService.java:104-111` при первом листинге.
- **Сделать:**
  1. `ApplicationRunner`/`CommandLineRunner` при старте: найти/создать MM-игрока и аккаунт
     (идемпотентно; ключ — из env, в БД только хэш; если env пуст — сгенерировать как сейчас и залогировать warning, не сам ключ).
  2. `ensureMarketMakerPlayer` в `MemeEventService` упростить до «найти существующего» (fallback на создание — на случай пустого env в тестах).
- **Приёмка:** рестарт exchange не создаёт второго MM и не затирает баланс; листинг после рестарта начисляет акции тому же MM.

### 1.3 Dockerfile и compose-entry
- **Сейчас:** Dockerfile в `services/exchange-service/` отсутствует; в `deploy/docker-compose.yml` сервиса нет
  (локальный compose — только Postgres+Mailpit).
- **Сделать:**
  1. Dockerfile: multi-stage (Gradle build → JRE 25), exec-form ENTRYPOINT, не-root пользователь,
     `-XX:MaxRAMPercentage=75`, без захардкоженного `-Xmx`.
  2. Entry `exchange` (+ позже `market-maker`, п. 5.1) в `deploy/docker-compose.yml` с env из `application.yml`, `depends_on` infra.
- **Приёмка:** `docker compose up exchange` поднимает сервис, `/actuator/health` зелёный.

### 1.4 TTL-чистка idempotency_keys (§7.2: TTL 24 ч)
- **Сейчас:** таблица и уникальный `(player_id,key)` есть, чистки нет.
- **Сделать:** `@Scheduled` (или SQL-job) удаляет строки старше 24 ч батчами по ~1000; метрика `exchange_idempotency_keys_expired_total`.
- **Приёмка:** тест: ключ старше TTL удалён, свежий не тронут; replay после чистки создаёт заявку заново (это штатно по TTL).

---

## Группа 2. Наблюдаемость (PLAN §12, §7.9)

### 2.1 Недостающие метрики
- **Есть:** `exchange_orders_total`, `exchange_match_duration_seconds`, `exchange_outbox_pending`,
  `exchange_rate_limited_total`, `exchange_idempotent_replays_total`.
- **Дописать:**
  - `exchange_orderbook_depth{ticker,side}` (gauge; обновлять при изменении стакана или по таймеру-сэмплеру);
  - `exchange_outbox_publish_lag_seconds` (gauge: `now - min(created_at)` неопубликованных);
  - `security_auth_failures_total{reason}` (401 по причинам: no_key/bad_key/revoked/expired_token).
- **Приёмка:** все три видны в `/actuator/prometheus`; lag растёт при остановленном Kafka (см. тест 4.1).

### 2.2 Swagger/OpenAPI в рантайме (PLAN M1)
- **Сейчас:** матчеры `permitAll` есть (`SecurityConfig.java:37`), зависимости springdoc нет — UI не работает.
- **Сделать:** добавить springdoc-openapi (Boot 4), отдавать `/v3/api-docs` и `/swagger-ui`; сгенерить из аннотаций или подключить готовый `contracts/openapi/exchange.yaml`.
- **Приёмка:** Swagger UI открывается, схемы совпадают с контрактом в `contracts`.

### 2.3 JSON-логи и OTel-экспорт (PLAN §12.2)
- **Сейчас:** зависимости (`build.gradle.kts:43-44`) есть, конфигурации нет; `trace_context` пишется из MDC вручную.
- **Сделать:**
  1. `logging.structured.format.console=ecs` (или logstash) в `application.yml`; поля `trace_id/span_id` автоматически.
  2. `management.otlp.tracing` / OTel agent-настройка под collector; Kafka observation включена по умолчанию с Boot starter.
  3. Проверить MDC cleanup в фильтрах (не течёт между виртуальными потоками).
- **Приёмка:** лог-строка — одна JSON-линия с `trace_id`; трейс exchange виден в collector и продолжается в Kafka-заголовке `traceparent` из outbox.

### 2.4 Дашборд exchange (PLAN §12.3, совместно с Никитой)
- **Сделать:** панель Grafana: rate orders/trades, p50/p95/p99 match, 4xx/5xx, outbox pending/lag,
  rate-limited, auth failures. Алерт: рост `exchange_outbox_pending` и p99 match duration.
- **Приёмка:** дашборд импортируется в стенд, алерты срабатывают на хаос-сценарии 4.1.

---

## Группа 3. Архитектурные пункты спеки (нужно решение: реализовать или ADR-отклонение)

### 3.1 In-memory стакан + executor на тикер + восстановление после рестарта (§7.4, §7.8; PLAN §7.1, §9.3)
- **Спека:** `sealed OrderCommand permits PlaceLimit, PlaceMarket, Cancel`; один поток-исполнитель на тикер
  сериализует все операции тикера; при старте стакан пересобирается из `orders` (`OPEN/PARTIALLY_FILLED`, порядок `seq`),
  восстанавливается счётчик `sequence`.
- **Сейчас:** матчинг DB-driven (запросы к `orders` под локами в транзакции) — функционально эквивалентно,
  но пунктов спеки нет и restart-теста нет.
- **Сделать (выбрать одно):**
  - **Вариант А (по спеке):** завести `OrderCommand`-исполнители и in-memory стакан, чтение/матчинг из памяти, персист — как сейчас.
  - **Вариант B (отклонение):** ADR в `docs/adr/` о DB-driven матчинге с обоснованием (проще консистентность, нет рассинхрона памяти/БД);
    написать restart-тест (п. 4.2) как доказательство эквивалентности.
- **Приёмка:** либо исполнитель+стакан в коде, либо ADR + тест «`docker restart exchange` посреди торгов → balances diff = 0».

### 3.2 `?enrich=true` у портфеля (§7.2, опционально ★)
- **Сделать (если не резать):** `GET /api/portfolio?enrich=true` — параллельно (StructuredTaskScope, preview-флаг)
  запросить last price у market-data и метаданные мема у meme-service, добавить `lastPriceMinor/title/imageUrl` в позиции;
  ошибка любого запроса отменяет остальные; дефолт `false`.
- **Приёмка:** при поднятых стабах позиции обогащены; при недоступном market-data — ошибка/partial по контракту, не молчаливый 200 без полей.
- **Примечание:** по PLAN §18 режется первым; BFF не использует. Можно закрыть решением «не реализуем» в ADR одной строчкой.

---

## Группа 4. Тесты по плану и хаос-сценарии (PLAN §7.6, §9.4, §15)

### 4.1 Kafka down ~2 мин
- **Сделать:** Testcontainers-сценарий или скрипт в `scripts/chaos/`: остановить Kafka → заявки создаются, outbox растёт,
  `exchange_outbox_pending`/lag растут → поднять Kafka → всё доставлено, `sequence` без дыр и дублей по `eventId`.

### 4.2 Restart посреди торгов
- **Сделать:** тест/скрипт: наставить заявки и сделки → `docker restart exchange` → стакан и балансы сходятся,
  новые заявки маттчатся, reconcile diff = 0 (с market-data или напрямую со снимком).

### 4.3 Конкурентный баланс
- **Сделать:** тест «100 параллельных заявок на один баланс → ровно 1 успешная, остальные `INSUFFICIENT_FUNDS`».

### 4.4 Property-тесты (jqwik)
- **Сделать:** инварианты на случайных последовательностях команд: деньги и акции не появляются/не исчезают;
  сумма `balance+reserved` по системе сходится (без SYSTEM-особенностей); `reserved <= balance`, `reserved_qty <= quantity` всегда.

### 4.5 Chaos-скрипты и postmortem
- **Сейчас:** `scripts/chaos/` — только `.gitkeep`.
- **Сделать:** скрипты §15 плана (Kafka down, restart, 1000 rps бот → 429 + p99 в норме, Redis down — поведение по ADR-0002)
  и шаблон postmortem в `docs/postmortems/`.

---

## Группа 5. Контракты и ADR

### 5.1 Contracts: records, round-trip тест, WireMock-стабы (PLAN M0 §2.2–2.3)
- **Сейчас:** `contracts/src/main/java` содержит только `Topics.java`; фикстуры JSON и `openapi/exchange.yaml` есть.
- **Сделать:**
  1. Records `TradeExecuted/OrderPlaced/OrderCancelled/OrderPartiallyFilled/OrderRejected/PlayerRegistered` + enums (владелец exchange).
  2. Round-trip тест сериализации (record → JSON → record) в `contracts`.
  3. WireMock-стабы в `contracts/stubs/exchange/`: `/api/me`, `/api/portfolio`, `/api/orders`, `/api/orderbook/{ticker}`,
     `/api/instruments`, `/api/trades`, `/internal/reconcile/portfolios` + примеры 429/422/409/replay.

### 5.2 ADR (PLAN §2.4)
- **Есть:** 0001 outbox/Kafka/DLT, 0002 rate-limit Redis fallback.
- **Написать:** модель резервирования (LIMIT/MARKET, возврат излишка); self-trade policy; формат/хранение/ротация API-ключей;
  восстановление после рестарта (или ADR-отклонение из п. 3.1); формула справедливой цены MM (п. 6.2).

---

## Группа 6. Market-maker (отдельный сервис, §7.10 / PLAN §13)

> Каталог `services/market-maker/src` пуст — не начат целиком. Делается после пунктов групп 1–2
> (нужны живые `/api/instruments`, `/api/orderbook`, market-data hype).

### 6.1 Скелет и инфраструктура
- Модуль `services/market-maker` (Spring Boot, virtual threads), конфиг env:
  `EXCHANGE_URL`, `MARKET_DATA_URL`, `MM_API_KEY`, `MM_REFRESH_MS`, `MM_SPREAD_MINOR`, `MM_LEVELS`, `MM_LEVEL_SIZE`,
  `MM_FAIR_K`, `MM_FAIR_H0`. Dockerfile + entry в `deploy/docker-compose.yml` (см. п. 1.3).

### 6.2 Стратегия котирования
1. Опрос `GET /api/instruments` каждые `MM_REFRESH_MS`; для каждого TRADING-тикера: `basePrice` (цена листинга),
   `hype` (`GET market-data /api/hype?window=5m` или SSE `/api/quotes/stream`), `lastPrice`, свой текущий стакан.
2. Fair price: `fair = base × (1 + k × ln(1 + hype/h0))` (формула фиксируется ADR, п. 5.2).
3. N уровней BUY ниже fair и SELL выше fair с шагом `spread`; перестановка — только если fair сдвинулась больше порога.
4. Новая заявка — новый `Idempotency-Key`; повтор по таймауту — с тем же ключом. Уважать 429/`Retry-After` (backoff).
5. Тикер исчез/`DELISTED` → прекратить котирование, отменить свои открытые заявки.

### 6.3 Наблюдаемость и тесты
- Метрики: `mm_orders_placed_total`, `mm_fair_price{ticker}`, `mm_inventory{ticker}`.
- Unit: расчёт fair, генерация уровней, решение о перестановке.
- WireMock-интеграция: exchange+market-data стабы, реакции на 429/409/404; smoke: новый инструмент → MM выставляет bid/ask.

**DoD MM:** обеспечивает ликвидность на демо-тикера через публичный API, лимит 50 rps не нарушает.

---

## Вне объёма (уже написано сверх спеки §7)

JWT-аутентификация с регистрацией/подтверждением email (`/api/auth/*`), `POST /admin/instruments`,
`GET /api/quotes`, `POST /api/me/api-key/rotate`. Считать принятыми расширениями контракта либо унести
отдельным решением в OpenAPI — к объёму выше отношения не имеют.
