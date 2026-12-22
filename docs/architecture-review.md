# Архитектурное ревью LOLance (Meme Exchange)

- **Дата:** 2026-12-22
- **Ветка:** `fix/exchange-mm-service-fix` (на момент ревью; исправления F1/F2 вынесены в ветку `fix/architecture-problems` с PR в `dev`)
- **Объект:** архитектура репозитория `meme-exchange` (10 сервисов, общие модули, инфраструктура, CI, документация)
- **Метод:** статический анализ репозитория и спецификации `docs/LOLance-spec.md`; рантайм-нагрузка не запускалась. Использованы практики `architecture-guidelines`, `software-architecture-doshi`, `software-architecture-magnus`, `technical-decision-making`.
- **Смежный документ:** `review.md` в корне — это code review `services/market-maker` (11 находок). Здесь оно не дублируется, а используется как свидетельство слабости контрактов на границе `market-maker ↔ exchange`.

---

## 1. Резюме

**Общая оценка: архитектура зрелая для учебного проекта, но документация и эксплуатационные инварианты систематически расходятся с кодом.** Сильные стороны: удачно выбранная событийная шина Kafka, транзакционный outbox, дизайн `exchange-service` с БД-ориентированным матчингом, продуманные ADR (идемпотентность, ретраи, дедупликация), DataLoader в GraphQL BFF, property-based тесты денежных инвариантов, широкая сеть load-tests.

**Пять главных архитектурных рисков:**

1. **Публикация outbox через Debezium подменила описанный в ADR/алертах in-app relay, но мониторинг остался от relay** — критичные алерты и дашборды ссылаются на несуществующие метрики и никогда не сработают.
2. **Contract-first не работает как архитектурный механизм:** модуль `contracts` подключён только у `notification-service`; остальные сервисы держат собственные DTO и разбирают события через `Map`, поэтому дрейф схем не ловится компилятором и тестами.
3. **Спецификация описывает другую систему:** MongoDB + Elasticsearch заменены на PostgreSQL + MinIO/S3, нет Loki/Alloy и Kafka UI, у `graphql-bff` нет подписок (graphql-ws) и Prometheus/OTel, `hype-news` получил собственную БД.
4. **Платформенные инварианты не общие:** 3 разных Gradle wrapper, 3 settings-файла, `security-starter` фактически использует 1 сервис из 10 (в `memeservice` — копия классов), у половины сервисов отсутствует OTel/Prometheus.
5. **Двунаправленная связность `memeservice ↔ exchange`** (события через Kafka в одну сторону, HTTP-опрос `ExchangeListingSyncService` в другую) и **два параллельных топика листингов** (`memes` и `MEME_PUBLISH`) при отсутствии единого канонического контракта.

**Рекомендация:** топологию микросервисов под 5-человечную команду не ломать (стоимость переписывания не оправдана на горизонте проекта). Зафиксировать выбор явно и закрыть разрывы платформенного слоя: «честный» outbox/алерты, единый канонический поток листингов, реальное подключение контрактов, единый build/CI baseline и ADR-гигиену.

---

## 2. Драйверы и ограничения

### 2.1 Контекст и ограничения
- Учебный/выпускной проект; команда из 5 человек с разделением зон ответственности (`docs/LOLance-spec.md §2`).
- Стек задан: Java 25, Spring Boot 4.x, Gradle Kotlin DSL; обязательные технологии по ТЗ — Kafka, PostgreSQL, ClickHouse, Redis, RabbitMQ, OTel/Prometheus/Grafana/Loki/Tempo, React+TS.
- Один основной рантайм — `deploy/docker-compose.yml` (фактически единственная описанная топология развёртывания).
- Ветвление: README и `.github/workflows/branch-policy.yml` описывают `main ← dev ← feature/*|fix/*`, тогда как `docs/LOLance-spec.md §4` требует trunk-based `feat/<service>` → PR в `main`.

### 2.2 Атрибуты качества (измеримые цели и сценарии)

| Атрибут | Цель (из спецификации/ADR) | Стресс-сценарий | Текущее подтверждение |
|---|---|---|---|
| Корректность денег и заказов | Нет двойного списания/начисления, инварианты проверены property-тестами | Рестарт `exchange` посреди матчинга, повтор заказа с тем же `Idempotency-Key` | `exchange-service`: jqwik-тесты, jacoco LINE ≥ 0.80, ADR `0003-db-driven-matching-restart` |
| Надёжность доставки событий | At-least-once, outbox в той же транзакции, DLT `<topic>.DLT`, алерт на backlog > 100 и publish lag > 60 с | Debezium/брокер недоступны 10 минут; ядовитое сообщение | Механизм есть (таблицы outbox + Debezium), но DLT-политики и метрик relay нет (см. F1) |
| Наблюдаемость | OTLP-трейсы 100 %, Prometheus-метрики, структурные JSON-логи, алерты из §13.5 | Деградация p99 матчинга, всплеск 401/403, расхождение reconcile | Частично: `graphql-bff` без метрик/трейсов и не скрейпится; часть алертов «мертва» (F1, F5) |
| Изменяемость (contract-first) | События и OpenAPI в `contracts`, fixture + round-trip на каждое событие, PR ревьюит не-владелец | Изменение формы `MemeListed` или добавление поля | Не enforced: только `notification-service` зависит от `contracts` (F2) |
| Операционная простота | `docker compose up` одной командой | Новый разработчик поднимает систему, меняет сервис и получает релевантный CI | Compose рабочий, но 5 инстансов Postgres, 3 Gradle-сборки, расхождения портов/тегов (F4, F6) |
| Производительность | p99 матчинга ≤ 0.05 с (`§13.5`), load-tests в `load-tests/` | 50 rps market-maker, всплеск заказов | Load-tests k6 есть почти на все сервисы; в CI не гоняются; фактический порог алерта 0.5 с вместо 0.05 с |
| Безопасность | Единый механизм API-ключей/JWT, internal/admin токены, RFC 9457, fail-open rate limit с метрикой | Ротация ключа, недоступность Redis | `security-starter` есть, но реально используется 1 сервисом; у остальных — собственные реализации (F3) |

### 2.3 Ключевые конфликты целей
- **Микросервисная гранулярность vs операционная ёмкость команды из 5 человек.** 10 сервисов + Debezium + 5 БД + Kafka + Redis + ClickHouse + RabbitMQ + S3 + observability-стек — это высокая когнитивная нагрузка; снижается только дисциплиной шаблонов, которой не хватает (разные сборки, копипаста security, разные форматы метрик).
- **Contract-first vs скорость сдачи.** Модуль `contracts` проектировался как единый контракт, но подключение к нему требует рефакторинга DTO в 8 сервисах; команда пошла по пути локальных моделей.
- **Наблюдаемость 100 % трейсов vs стоимость/простота.** Часть сервисов исключена из трассировки/метрик без зафиксированного решения.
- **Точность документации vs скорость изменений.** Спецификация и ADR отстали от кода сильнее, чем допустимо для документации, на которую ссылаются алерты и postmortem-шаблон.

---

## 3. Карта архитектуры

### 3.1 Компоненты и зоны ответственности

| Компонент | Ответственность | Хранилище (владелец) | Синхронные связи | Асинхронные связи |
|---|---|---|---|---|
| `exchange-service` | Игроки, auth/API-ключи, счета, заказы, матчинг, orderbook/trades WebSocket, rate limit | PostgreSQL `exchange` (Flyway V1–V12), Redis (`rl:*`) | Вызовы: нет (только входящие) | Produce: `orders`, `trades`, `players`; Consume: `MEME_PUBLISH` (листинги) |
| `market-maker` | Котирование N уровней вокруг fair price | нет | `exchange` REST, `market-data` REST | нет |
| `memeservice` | Каталог мемов, листинги/делистинги, реакции, новости→hype, загрузка картинок | PostgreSQL `memeservice`, S3/MinIO `memes` | `hype-news` (polling), `exchange` (scheduled sync листингов) | Produce: `memes`, `MEME_PUBLISH`, `hype`, `news`; Consume: нет |
| `meme-source` | Генерация/импорт мемов (Python) | — | `meme-service` REST | — |
| `meme-starter` | Начальные данные (Python + init-скрипты) | PostgreSQL `meme_starter` | `memeservice` (при импорте) | — |
| `hype-news` | Новости-триггеры hype | PostgreSQL `news` (собственный) | `memeservice` polling | — |
| `crowd-simulator` | Синтетическая толпа: просмотры/лайки/репосты, viral-режим | — (in-memory очередь) | `meme-service` REST (батчи) | Consume: `memes`; DLT `memes.DLT` |
| `market-data-service` | Read-модель: свечи, hype, лидерборд, SSE, reconcile | ClickHouse `marketdata`, Redis (`quotes:*`, `hype:*`, `lb:*`) | `exchange` internal reconcile | Consume: `trades`, `hype`, `players`, `memes` + DLT |
| `notification-service` | Подписки, доставка (Telegram/email), дайджесты, ретраи, дедупликация | PostgreSQL `notification` | `exchange`, `market-data` (шлюз уведомлений?) | Consume: `trades`, `hype`, `news`, `players`, ...; RabbitMQ retry-лестница + `notify.dlq` |
| `graphql-bff` | Единый GraphQL для UI, агрегация, частичные ответы, circuit breaker, DataLoader | — | `exchange`, `memeservice`, `market-data-service` | нет (подписки graphql-ws не реализованы) |
| `web-ui` | SPA (React/TS/Vite), nginx | — | `graphql-bff` (+ напрямую `exchange` WebSocket) | — |
| Несервисные узлы | `kafka` + `kafka-init`, `debezium-connect` + `debezium-init`, `redis`, `clickhouse`, `rabbitmq`, `mailpit`, `minio`, `otel-collector`, `tempo`, `prometheus`, `grafana` | — | — | — |

```mermaid
flowchart LR
  UI[web-ui] --> BFF[graphql-bff]
  BFF --> EX[exchange-service]
  BFF --> MEME[memeservice]
  BFF --> MD[market-data-service]
  MM[market-maker] --> EX
  MM --> MD
  SRC[meme-source] --> MEME
  MRUN[meme-starter] --> MEME
  MEME --> NEWS[hype-news]
  CROWD[crowd-simulator] --> MEME
  MD --> EX
  EX --> PG1[(PG exchange)]
  MEME --> PG2[(PG memeservice)]
  MEME --> S3[(MinIO)]
  MD --> CH[(ClickHouse)]
  MD --> RED[(Redis)]
  EX --> RED
  NOTIF[notification-service] --> PG3[(PG notification)]
  NEWS --> PG4[(PG news)]
  PG1 --> DEB[Debezium]
  PG2 --> DEB
  DEB --> K[(Kafka)]
  K --> EX
  K --> MD
  K --> CROWD
  K --> NOTIF
  MEME -. outbox_events .-> PG2
  EX -. outbox .-> PG1
  NOTIF --> RMQ[(RabbitMQ)]
```

### 3.2 Владение данными (data ownership)

| Хранилище | Владелец | Проверка |
|---|---|---|
| PostgreSQL `exchange` | `exchange-service` | PASS — отдельный инстанс, миграции только в сервисе |
| PostgreSQL `memeservice` | `memeservice` | PASS — отдельный инстанс |
| PostgreSQL `notification` | `notification-service` | PASS |
| PostgreSQL `news` | `hype-news` | PASS, но в спецификации этой БД нет (дрейф) |
| PostgreSQL `meme_starter` | `meme-starter` | PASS (инфраструктурный сид) |
| ClickHouse | `market-data-service` | PASS по compose; DDL/ретеншн не подтверждены (NOT_RUN) |
| MinIO/S3 `memes` | `memeservice` | PASS |
| Redis | **никто единолично** | FAIL — ключи `rl:*` пишет/читает `exchange`, `quotes:*`, `hype:*`, `lb:*` — `market-data`; общий инстанс без разделения БД/политики отказа |
| Kafka-топики | контрактная шина; формально владелец события — продюсер | PASS по владельцу продюсера, FAIL по каноничности: `memes` и `MEME_PUBLISH` несут одни и те же листинги |

### 3.3 Схема зависимостей и направление

- **Ожидаемое направление:** UI → BFF → доменные сервисы; доменные сервисы общаются через Kafka (события) и явные REST-контракты; общий код — через `contracts` и `libs:security-starter`.
- **Фактическое:** `contracts` используется только `notification-service`; `security-starter` — только им же; остальные держат DTO/конфиги безопасности локально.
- **Цикл на уровне сервисов:** `memeservice → exchange` (Kafka `MEME_PUBLISH`) и `memeservice → exchange` (HTTP `ExchangeListingSyncService` опрашивает `/api/...` инструменты exchange каждые 30 с) — двунаправленная временная связность. `market-data → exchange` (`/api/internal/reconcile/portfolios`) — односторонняя, задокументирована в ADR; `graphql-bff → {exchange, memeservice, market-data}` — намеренная агрегация.
- **Вывод:** граф сервисов **циклический (FAIL)**, направление зависимостей платформенно не enforced.

---

## 4. Архитектурные решения: что сделано хорошо

1. **DB-driven матчинг в `exchange` (ADR `0003-db-driven-matching-restart`).** Отказ от in-memory order book в пользу SQL-матчинга с блокировкой префикса противоположных заказов снимает проблему рассинхрона после рестарта; дополнен jqwik-тестами и порогом покрытия. Цена (SQL-нагруженность, prefix-lock) осознана в ADR.
2. **Транзакционный outbox + Debezium WAL.** Идея сохранять событие в той же транзакции, что и изменение состояния, и публиковать через WAL-коннектор корректна и даёт at-least-once без dual-write. Проблема не в механизме, а в расхождении с документацией/алертами (F1).
3. **`exchange` rate limit с fail-open.** Redis fixed-window + локальный fallback на недоступность Redis, метрики по источнику и отдельная метрика недоступности — хороший пример явного выбора при деградации (ADR `0002-rate-limit-redis-fallback`).
4. **Уведомления:** двухуровневая дедупликация (`notification_log` + `sent_notifications` со SHA-256 и состояниями) и TTL-лестница ретраев RabbitMQ с jitter и DLT — сильный, хорошо задокументированный дизайн (ADR `0001-retry-scheme-and-dlq`, `0002-deduplication`).
5. **GraphQL BFF:** DataLoader в `MemeController`, `HypeController`, `MarketQuoteController` решает N+1; `HttpClientBuilder` задаёт read-timeout; есть Resilience4j circuit breaker и типизированные `TransientUpstreamException`/частичные ответы; 26 тестов, включая WireMock.
6. **Денежные инварианты:** jqwik property-тесты, JaCoCo LINE ≥ 0.80 в `exchange`, `SourceHygieneTest` (запрет Jackson 2 в exchange) — редкая для учебного проекта зрелость.
7. **Граница `market-maker`:** чистая `QuotingStrategy` без I/O/Spring, единый `Deadline`, Idempotency-Key, Retry-After, adoption ордеров после рестарта — удачное разделение политики и инфраструктуры (детали дефектов — в `review.md`).
8. **Наблюдаемость как замысел:** OTLP в compose (collector/tempo/prometheus/grafana), structured logging ECS в exchange, отдельные дашборды и алерты для exchange и notification.
9. **Широкие load-tests:** `load-tests/` покрывает k6-сценариями почти все сервисы, есть отдельные `scenarios/exchange-rps.js`, `market-maker-rps.js`, chaos-скрипт для notification.
10. **ADR-культура:** решения записываются с отвергнутыми альтернативами и последствиями; postmortem-шаблон присутствует.

---

## 5. Находки

Шкала: **Critical** — ломает заявленные архитектурные гарантии/наблюдаемость незаметно; **High** — системный разрыв между замыслом и реализацией, дрейф контрактов/платформы; **Medium** — заметный риск или долг; **Low** — гигиена/нейминг.

### Critical

**F1. Outbox-публикация и наблюдаемость разъехались: алерты и дашборды описывают несуществующий in-app relay.**
- `docs/adr/0001-exchange-outbox-kafka-dlt.md`, `docs/LOLance-spec.md §6/§7/§13`, `deploy/observability/prometheus/alerts.yml`, Grafana-дашборды и postmortem-шаблон ссылаются на `exchange_outbox_pending`, `exchange_outbox_publish_lag_seconds`, `exchange_outbox_publish_success_total/failure_total/dlt_total`, DLT-топики и поля `attempts/available_at/dead_at`.
- Фактически в `exchange-service` relay отсутствует: есть только запись в `outbox` и `OutboxCleanupScheduler` (единственная метрика `exchange_outbox_cleaned_up_total`, `infrastructure/persistence/OutboxCleanupScheduler.java`). Публикация — исключительно внешним Debezium (`deploy/exchange-connector.json`: `routedByValue`, `snapshot.mode=no_data`), без DLT/retry-семантики и без заголовка `schema-version`, требуемого §6.2.
- Миграции `V3__outbox_relay_columns.sql`, `V5__outbox_dlt_dedup.sql`, `V6__outbox_guards.sql`, `V7__outbox_claim_index.sql` остались «мёртвой» схемой.
- Следствия: правила `ExchangeOutboxBacklog` / `ExchangeOutboxPublishStalled` **никогда не сработают**; нет сигнала о лаге Debezium/слоте репликации; нет DLT для exchange-событий; `PostgresConnector` для `memeservice` (`deploy/config.json`) не пробрасывает `traceparent` и `schema-version`; очистка outbox по возрасту (1 ч) не учитывает фактическую публикацию (при простое Debezium > 1 ч и пересоздании слота/снапшоте события несгораемо теряются).
- Статус: на момент ревью — FAIL по наблюдаемости и по контракту событий; ADR устарел, но не помечен `superseded`. **Исправлено (2026-12-22, ветка `fix/architecture-problems`):** возвращён in-app `OutboxKafkaPublisher` с метриками backlog/лага, DLT и заголовком `schema-version`; очистка outbox удаляет только опубликованные/мёртвые строки; Debezium-коннектор exchange удалён из compose, ADR и `deploy/README.md` обновлены.

**F2. Contract-first не работает: общий модуль контрактов подключён у одного сервиса из десяти.**
- `build.gradle.kts` всех сервисов, кроме `notification-service`, не содержат `project(":contracts")`; при этом в `contracts` уже есть дублирующиеся пакеты `io.lolance.contracts.events.*` и `io.lolance.contracts.exchange.*` (повторяются `OrderPlaced`, `TradeExecuted`, `PlayerRegistered`).
- `memeservice` держит собственные event-записи (`com.lolance.memeservice.event.*`), `market-data-service` разбирает события через `Map`-декодер (`EventDecoder` с маппингом типов на топики), `graphql-bff` — собственные DTO для всех внешних вызовов, `crowd-simulator` и `market-data` — собственные ручные DLT-продюсеры.
- Round-trip тесты (`contracts`: `EventContractRoundTripTest`, `EventsRoundTripTest`) проверяют только сам модуль; потребительские контрактные тесты отсутствуют. Изменение поля в событии не завалит сборку ни одному потребителю.
- Следствия: дрейф схем между продюсерами и потребителями, невозможность использовать `schemaVersion` для эволюции (заголовок вообще не передаётся), фикстуры и WireMock-стабы (`contracts/stubs` только для exchange) не переиспользуются. Уже сейчас фиксируется расхождение: спецификация знает только топик `memes`, реальность — `MEME_PUBLISH` (см. F4).
- Статус: на момент ревью — FAIL по проверке «единый источник контрактов». **Исправлено (2026-12-22, ветка `fix/architecture-problems`):** `io.lolance.contracts.events` стал единственным источником событий (дубли из `contracts.exchange` удалены, все записи с `@JsonIgnoreProperties(ignoreUnknown = true)` и фабриками), `contracts` подключён к `memeservice`, `market-data-service`, `crowd-simulator` и `exchange-service` (composite build), локальные копии событий удалены, декодеры `market-data`/`crowd-simulator` валидируют по контрактным записям, `detect-changed-services.sh` учитывает новые зависимости.

### High

**F3. Платформенные инварианты не общие: security, сборка, observability.**
- **Security:** `libs/security-starter` (StaticTokenFilter, ApiKeyAuthenticationFilter, Problem handlers и т.д.) подключён только в `notification-service`. `memeservice` содержит почти идентичную копию (`com.lolance.memeservice.security.*`), `exchange-service` — свою (`infrastructure/security`), а `graphql-bff`, `market-data-service`, `crowd-simulator` (`CrowdSecurityConfiguration`), `hype-news` (`NewsSecurityConfiguration`) — собственные `SecurityFilterChain` с `@Value`-токенами. Любое изменение политики auth/RFC-9457 нужно вносить в 5+ местах; поведение ошибок и ротация ключей будут расходиться.
- **Build:** три независимых Gradle-сборки с разными версиями wrapper: корень `gradle-9.5.1` (с `distributionSha256Sum`), `exchange-service` `9.0`, `market-maker` `9.2.1`; три `settings.gradle.kts`. Корневой `settings.gradle.kts` смешивает плоские модули (`:market-data-service`, `:memeservice`, `:hype-news`) и вложенные (`:services:graphql-bff`, `:services:notification-service`, `:libs:security-starter`). `exchange-service` зависит от живой БД на этапе компиляции: jOOQ codegen интроспектирует PostgreSQL, поэтому CI поднимает Postgres, вручную накатывает Flyway SQL и использует `postgres:16` против `postgres:17` в compose. В `notification-service` захардкожены JUnit 5.11/Mockito 5.14/WireMock 3.9/Jackson 2 BOM, тогда как `contracts` тянет и Jackson 2, и Jackson 3, а `exchange` запрещает `com.fasterxml` через тест.
- **CI:** `.github/workflows/ci.yml` + `detect-changed-services.sh` покрывают сервисы, но `market-data-service` и `crowd-simulator` вынесены в отдельные PR-only workflow; нет сборки Docker-образов и compose smoke-теста (образы собираются только в workflow market-maker/market-data/crowd), нет линта и dependency-scan. Карта изменений `detect-changed-services.sh` учитывает `contracts` только для `contracts` + `notification` — при подключении остальных сервисов к `contracts` их сборки не перезапустятся.
- **ADR:** дублирование номеров `0001`, `0002`, `0003`, `0004` (exchange и notification в одном каталоге `docs/adr`), нет индекса со статусами (`accepted/superseded`), нет ADR на фактически принятые решения: Debezium вместо app-relay, топик `MEME_PUBLISH`, замена Mongo/ES на PG/S3, отдельная БД `hype-news`, исключение `graphql-bff` из метрик.
- Статус: FAIL.

**F4. Два параллельных потока листингов и дрейф топологии Kafka.**
- `memeservice` через `AfterCommitMemeEventListener` пишет в outbox две записи: `MemeListed → memes` и `MemeListed → MEME_PUBLISH` (отдельный deterministic-id), `MemeDelisted` — в оба топика; `MemeExchangePublishRequested → MEME_PUBLISH`. `exchange` читает только `MEME_PUBLISH` (`exchange.kafka.memes-topic=${EXCHANGE_MEMES_TOPIC:MEME_PUBLISH}`), `crowd-simulator` и `market-data-service` — `memes`. В спецификации (§5.6, §6.1) топика `MEME_PUBLISH` нет.
- `kafka-init` создаёт все топики с 6 партициями и задаёт `cleanup.policy=compact` на `memes`, `MEME_PUBLISH`, `players`, тогда как спецификация фиксирует 3 партиции, `delete` для `memes` (7 дней) и compact только для `players`. Отдельная контрактная поверхность (compacted topic как хранилище состояния) нигде не задокументирована; `MEME_PUBLISH` и `memes` — два независимых представления одного доменного факта, что удваивает шанс расхождения и вводит потребителей в заблуждение.
- Дополнительно: `market-data-service` использует группу `${...}-catalog-v2` (признак ручной ротации контрактного поведения), а маршрутизация Debezium основана на колонке `topic` в outbox — изменение имени топика в коде без изменения конфигурации/ADR не отслеживается.
- Статус: FAIL по «один канонический контрактный поток».

**F5. `graphql-bff` не выполняет часть заявленной роли и не наблюдаем.**
- В `services/graphql-bff` нет ни одного `@SubscriptionMapping`/WebSocket-конфига (поиск по `SubscriptionMapping|WebSocket|graphql-ws|SseEmitter|Flux<|Publisher<` — 0 совпадений), тогда как §12 требует подписки `quotes(tickers)` и `hypeUpdates(tickers)` через graphql-ws над SSE. UI-путь реального времени через BFF отсутствует.
- В `build.gradle.kts` BFF нет `micrometer-registry-prometheus` и `micrometer-tracing-bridge-otel`/OTLP; `deploy/observability/prometheus/prometheus.yml` не содержит таргета `graphql-bff`, а метрики `bff_downstream_calls`, `bff_downstream_seconds`, `bff_partial_responses` не эмитятся. Единственная точка агрегации — «чёрный ящик» без метрик/трейсов, при том что на неё завязан весь UI.
- `group = "com.idfinance"`, пакет `com.idfinance.bff` — чужой неймспейс в проекте `io.lolance`.
- Положительно: DataLoader (N+1), таймауты чтения, CB, X-API-Key проброс — PASS.

### Medium

**F6. Операционная фрагментация и «compose-only» топология.**
- 5 инстансов PostgreSQL (`postgres`, `exchange-postgres`, `meme-starter-db`, `news-postgres`, `notification-postgres`), плюс ClickHouse, Redis, RabbitMQ, Kafka (single-node, RF=1, min ISR=1), Debezium, MinIO, 4 узла observability. Для разработки это приемлемо, но нет описания production-топологии, резервного копирования, ретеншена (кроме заметок в ADR), а очистка outbox по возрасту создаёт окно потери событий (F1).
- Образы `debezium/connect:latest`, `pgsty/minio:latest`, `pgsty/mc:latest`; Grafana включает анонимный доступ `Viewer`; секреты — через env/compose; healthcheck'и есть не у всех сервисов; `debezium-connect` — единая точка отказа для обоих продюсеров событий (`exchange` и `memeservice`).
- Отсутствуют Loki/Alloy и Kafka UI из спецификации §5; `prometheus.yml` не скрейпит `graphql-bff`; `alerts.yml` содержит только группы Exchange и Notification — нет `up == 0`, всплеска auth-ошибок (`security_auth_failures_total`), reconcile-расхождений; порог p99 матчинга в алерте 0.5 с против 0.05 с в §13.5.

**F7. Двунаправленная связность `memeservice ↔ exchange` и скрытые синхронные связи.**
- `ExchangeListingSyncService` (`services/memeservice/.../integration/exchange`) каждые 30 с ходит в `exchange` REST (`fetchExchangeTickers`) и ре-публикует отсутствующие листинги в outbox. Это делает `memeservice` одновременно продюсером событий для `exchange` и HTTP-клиентом `exchange`, то есть цикл зависимостей и требование порядка запуска. Таймауты 2 с/3 с выставлены, HTTP вынесен из транзакции (хорошо), но связь не описана в матрице зависимостей §2.1 и не отражена в ADR.
- `market-data-service` админским reconcile вызывает внутренний endpoint `exchange` (`/api/internal/reconcile/portfolios`) — легитимно, но это ещё один синхронный вызов в графе, который нужно держать в fitness-проверках.
- `web-ui`: напрямую к `exchange` WebSocket — граница UI→BFF не полностью соблюдена (требует подтверждения конфигом nginx; помечено как частично проверенное).

**F8. Общий Redis без владельца и без единой политики деградации.**
- `exchange` пишет `rl:*` (rate limit), `market-data` — `quotes:*`, `hype:*`, `lb:*`. Один инстанс без персистентности. Fail-open с локальным fallback реализован только в `exchange` (ADR `0002-rate-limit-redis-fallback`); поведение `market-data` при отказе Redis и согласование TTL (quotes 15m, hype и др.) не описаны и не тестировались. Нужен либо явный ADR о разделяемом Redis с namespace-политикой и локальными fallback-политиками, либо разнесение по логическим БД/инстансам.

**F9. Контрактная граница `market-maker ↔ exchange` не защищает от рассинхрона валидации.**
- Существующий `review.md` уже зафиксировал: `MarketMakerProperties` допускает `levelSize > 10000` (лимит `PlaceOrderRequest.qty`), любой `hypeWindow` (market-data поддерживает 1m/5m/15m/1h), `maxPosition 20000` больше total supply 10000; отмена котировок при ошибке не блокирует выставление нового плана (риск дублей), SELL-уровни не учитывают `reservedQuantity`. На архитектурном уровне это следствие отсутствия общей валидационной схемы/OpenAPI-контракта и идемпотентной семантики отмены на границе сервисов: DTO и ограничения продублированы в трёх местах (exchange, market-data, market-maker) без генерации/проверки.
- Рекомендация: контрактные тесты и OpenAPI-схемы (или shared validation library) для параметров, пересекающих сервисы; явная семантика `DELETE quotes` (идемпотентность и отчёт об оставшихся ордерах).

**F10. Неравномерность тестовой и доказательной базы.**
- `hype-news`: 14 main-файлов и 0 тестов; `market-data-service`: 3 теста, интеграционный тест без Testcontainers для ClickHouse; `memeservice` не имеет Testcontainers для Kafka (только PG); chaos-сценарии автоматизированы только для notification (`load-tests/notification/chaos-notification.ps1`); load-tests не запускаются в CI и не имеют зафиксированных pass/fail-целей, кроме ручного `README`.
- Нет архитектурных fitness-тестов (ArchUnit и т.п.) на правила зависимостей, отсутствие прямых обращений к чужим БД, обязательное использование `contracts`.

**F11. Ретеншен и рост данных.**
- `notification_log` растёт без ограничения (зафиксировано как consequence в `0002-deduplication.md`); outbox `exchange` чистится по возрасту 1 ч без статуса публикации; компактные топики Kafka не имеют настроек `min.cleanable.dirty.ratio`/ретеншена в `kafka-init`; ClickHouse-ретеншен не подтверждён. Для курсового проекта не блокер, но должны быть либо записаны как принятый риск, либо закрыты TTL/policies.

### Low

**F12. Нейминг и документационная гигиена.**
- README: `meme-service` / `bot-starter`, фактически каталоги `memeservice` / `meme-starter`; пакеты: `io.lolance.*` у большинства сервисов против `com.lolance.memeservice` и `com.idfinance.bff`; переменные Kafka: `KAFKA_BOOTSTRAP` vs `KAFKA_BOOTSTRAP_SERVERS`; порты/алиасы в compose расходятся со спекой (meme-service 8080 vs 8082, bff 8085 vs 8080); ветвление `feature/*|fix/*` + `main←dev` против `feat/<service>→main` в §4; `docs/observability/grafana/dashboards` и `deploy/grafana` — два места для дашбордов; `meme-service` в compose, но `memeservice` в build context; в репозитории замечен локальный `target/` (Maven-наследие) и `V12....conf` рядом с миграцией.
- Внутрисервисная структура при этом в целом хорошая: `exchange` — `api / application / domain / infrastructure`; `market-maker` — feature-пакеты + чистая стратегия; `memeservice` — domain/integration/security; `market-data` — `api / ingestion / projection / storage`. Это PASS по связности ответственностей.

**F13. DLT-обработка реализована по-разному в каждом сервисе.**
- `crowd-simulator` вручную продюсирует в `memes.DLT`, `market-data` использует свой `EventDecoder` и DLT, `exchange` — `CommonErrorHandler` с `KafkaTemplate`. Общего контракта/шаблона для DLT и метрики `kafka_dlt_messages_total` (на которую есть алерт только для notification) нет; в `exchange` DLT-топики создаются `kafka-init`, но путь ошибок не наблюдаем.

---

## 6. Сравнение вариантов структуры (trade-off)

Оценка усилий — экспертная, в человеко-днях, для команды из 5 человек; не измерение.

| Критерий | A. Status quo (10 сервисов, как есть) | B. Консолидация в 3–4 деплой-юнита (модульный монолит по bounded context) | C. Status quo + платформенный baseline (рекомендуется) |
|---|---|---|---|
| Корректность/надёжность | Средняя: механизмы есть, но F1/F4 создают скрытые дыры | Высокая: транзакции и контракты внутри модулей | Средне-высокая: чиним outbox-наблюдаемость, канонический топик, контрактные тесты |
| Изменяемость | Низкая: дублирование DTO/security, 3 сборки | Высокая внутри модулей, но межмодульные контракты всё равно нужны | Средняя: `contracts` становится реальным, build унифицирован |
| Операционная стоимость | Высокая для 5 человек | Низкая: 3–4 деплой-юнита, меньше сетевых границ | Сохраняется высокая, но становится управляемой (шаблоны, CI, runbook) |
| Когнитивная нагрузка | Высокая | Ниже | Средняя: правила и fitness-тесты компенсируют число сервисов |
| Сроки/риск переписывания | 0 | Очень высокий (перенос БД, событий, UI-контрактов; недели, риск регрессий к защите) | Низкий-средний (1–2 недели точечных работ) |
| Обратимость | — | Низкая | Высокая: решения фиксируются ADR, консолидация остаётся опцией на потом |
| Соответствие курсовому ТЗ (микросервисы, Kafka, полиглот-хранилища) | Да | Частично (нарушает дух задания) | Да |

**Решение (предложение):** вариант **C**. Для учебного проекта микросервисная топология соответствует ТЗ и уже реализована; переписывание в монолит не окупается. Однако нужно зафиксировать это как осознанное решение (ADR «Почему остаёмся на микросервисах при команде 5 человек») и закрыть платформенные разрывы. Триггер пересмотра: если проект выходит за рамки курса и команда не растёт, пересмотреть консолидацию в 3–4 деплой-юнита (Trading, Content, Analytics/Read, Edge/BFF).

---

## 7. Fitness-функции и проверка архитектуры

Формат: **PASS / FAIL / NOT_RUN** с доказательством.

| # | Проверка | Статус | Доказательство |
|---|---|---|---|
| 1 | У каждого атрибута качества есть измеримая цель и сценарий | FAIL | Цели есть в спеке/ADR, но нет автоматических ворот; load-tests не в CI; порог алерта p99 0.5 с vs 0.05 с в §13.5 |
| 2 | Граф зависимостей ацикличен | FAIL | `memeservice → exchange` (Kafka `MEME_PUBLISH`) и одновременно `memeservice → exchange` (HTTP-опрос `ExchangeListingSyncService`) — двунаправленная временная связность; строгого цикла синхронных вызовов нет, но архитектурная зависимость не однонаправленная |
| 3 | Направление зависимостей соответствует замыслу (UI→BFF→сервисы, общее — через контракты) | FAIL | `contracts`/`security-starter` используются 1 сервисом; UI ходит к exchange WebSocket напрямую (частично подтверждено); доменные DTO продублированы |
| 4 | У каждого хранилища ровно один владелец | FAIL | Реляционные БД/ClickHouse/S3 — PASS, но Redis общий для exchange (rate limit) и market-data (quotes/hype/lb) без единой политики; Kafka: два параллельных топика листингов |
| 5 | Нет прямых обращений к чужой БД | PASS (по compose и конфигам) | Отдельные инстансы Postgres; сервисы ходят только через REST/Kafka. Исчерпывающий grep не выполнялся — статус ограничен конфигурацией |
| 6 | Контракты — единый источник истины | FAIL | `contracts` подключён только в `notification-service`; дубли внутри `contracts`; фикстуры/стабы используются только частично |
| 7 | Единый security baseline | FAIL | Только `notification-service` использует `libs:security-starter`; `memeservice` — копия; остальные — собственные конфиги |
| 8 | Единый build/wrapper и воспроизводимость | FAIL | 3 Gradle wrapper (9.5.1 / 9.0 / 9.2.1), 3 settings; `exchange` jOOQ codegen требует живую БД; CI PG16 vs compose PG17 |
| 9 | CI покрывает все сервисы | PASS (с оговорками) | `ci.yml` + отдельные workflow покрывают сервисы; нет Docker build для большинства, compose smoke, линта, dependency scan |
| 10 | Наблюдаемость: метрики + трейсы + структурные логи на сервис | FAIL | `graphql-bff` без Prometheus/OTel и не скрейпится; `market-maker` без OTel-зависимостей; `hype-news` без OTel; Loki/Alloy отсутствуют; алерты ссылаются на несуществующие метрики (F1) |
| 11 | Алерты соответствуют реальным метрикам и целям | FAIL | `exchange_outbox_pending`, `exchange_outbox_publish_lag_seconds` не эмитятся; порог p99 0.5 vs 0.05; нет `up==0`, auth-spike, reconcile-diff |
| 12 | ADR актуальны, уникальны, с отвергнутыми альтернативами | FAIL | Дубли номеров 0001–0004, нет индекса/статусов; ADR-0001 устарел; ключевые решения (Debezium, MEME_PUBLISH, PG/S3, BFF-исключение) не записаны |
| 13 | Real-time путь UI по спецификации (graphql-ws подписки) | FAIL | В BFF нет subscription-механизма; exchange WebSocket есть, но не через BFF |
| 14 | N+1 в BFF решён | PASS | DataLoader в `MemeController`, `HypeController`, `MarketQuoteController`; 26 тестов BFF |
| 15 | Денежные инварианты защищены тестами | PASS | jqwik property-тесты + jacoco LINE ≥ 0.80 в `exchange` |
| 16 | Тестовая пирамида равномерна, есть интеграционные доказательства | FAIL | `hype-news` 0 тестов; `market-data` без ClickHouse Testcontainers; chaos только notification; load-tests не в CI |
| 17 | Спецификация соответствует реализации | FAIL | Mongo/ES → PG/S3; нет Loki/Kafka UI; hype-news получил свою БД; MEME_PUBLISH; порты/ветвление; 6 партиций vs 3 |
| 18 | Восстановление после сбоя Debezium/очистки outbox | FAIL | Нет DLT/retry-семантики; очистка по возрасту без статуса публикации; лаг коннектора не наблюдается |
| 19 | Ретеншен данных определён | FAIL | `notification_log` не ограничен; outbox 1 ч; компакт-топики без политики; ClickHouse — NOT_RUN |
| 20 | Архитектурные правила проверяются автоматически (fitness-тесты) | FAIL | Есть только `SourceHygieneTest` в exchange; ArchUnit/правил границ нет |

**Не проверено (NOT_RUN):** фактический формат логов каждого сервиса (ECS подтверждён только для `exchange`), DDL/ретеншен ClickHouse, реальные прямые вызовы `web-ui` к `exchange` WebSocket, рантайм-поведение alert-правил (статическая проверка по именам метрик), реальное содержимое `web-ui`-клиентов и nginx-конфига.

---

## 8. Рекомендации и план эволюции

Приоритизация по влиянию на архитектурные гарантии; сроки — оценка.

### P0 — «Честность» архитектуры и наблюдаемости (≈3–5 дней)
1. **Решение по outbox-публикации (ADR + код/док):** выбрать один путь — (а) вернуть/дописать in-app relay с метриками `pending/lag/publish_*`, DLT и guard-ами (миграции V3/V5/V6/V7 уже есть), либо (б) официально закрепить Debezium-путь и удалить/переписать мёртвые алерты, дашборды, postmortem-шаблон и ADR-0001 (пометить `superseded`). В обоих случаях: алерт на лаг Debezium/слота (`debezium_metrics` или Kafka consumer lag), защита от потери событий при очистке (cleanup только для записей старше N часов И/ИЛИ отключение очистки при отставшем слоте), `schema-version` в обоих коннекторах, `traceparent` в коннекторе `memeservice`.
2. **Привести алерты и дашборды к реальности:** убрать/реализовать `exchange_outbox_*`; согласовать порог p99 с §13.5 (0.05 с) или осознанно изменить спеку; добавить `up == 0`, auth-spike (`security_auth_failures_total`), reconcile-diff; перенести все дашборды в один каталог. Владелец: платформа/наблюдаемость + владелец exchange.
3. **Канонический поток листингов:** выбрать один топик (`memes` или явно `memes` + `MEME_PUBLISH` как отдельный публичный контракт с другим смыслом), обновить `memeservice`, `exchange`, `crowd-simulator`, `market-data`, `kafka-init`, спека §5.6/§6.1 и ADR. Синхронизировать число партиций/cleanup-политику с ТЗ или зафиксировать отклонение. Владелец: владелец memeservice + exchange.
4. **Единый build/CI baseline:** один wrapper и один settings (или явное решение в ADR), устранить live-DB зависимость jOOQ-кодогенерации (DDLDatabase как в notification либо committed generated sources), выровнять PG16→17, добавить в CI сборку образов и compose smoke-тест, линт/dependency-scan, включить `market-data`/`crowd` в основной pipeline. Владелец: платформа/CI.
5. **Контракты — минимальное внедрение:** подключить `project(":contracts")` (или published artifact) во все сервисы, которые потребляют/производят события; перевести `Memeservice`/`market-data` на общие event-записи; удалить дубликаты `contracts/events` vs `contracts/exchange`; добавить в каждый сервис-потребитель тест round-trip по фикстурам. Владелец: платформа + по одному PR от владельца каждого сервиса.

### P1 — Платформенные инварианты и документация (≈4–7 дней)
6. **Security baseline:** либо перевести все сервисы на `libs:security-starter` (удалить копию в `memeservice`), либо явно записать в ADR, почему каждый сервис имеет свою конфигурацию, и вынести общий контракт ошибок/тестовый kit; привести RFC 9457 к единому виду. Владелец: владелец security-starter + владельцы сервисов.
7. **Наблюдаемость по сервисам:** добавить Prometheus-реестр и OTel в `graphql-bff`, OTel — в `hype-news` и `market-maker`; реализовать `bff_downstream_calls/seconds`, `bff_partial_responses`; подключить `graphql-bff` в `prometheus.yml`; решить судьбу Loki/Alloy (реализовать или обновить спеку/ТЗ); проверить структурные JSON-логи во всех сервисах; зафиксировать NOT_RUN-пункты. Владелец: владельцы сервисов + платформа.
8. **ADR-гигиена:** переименовать ADR в уникальные ID (например, `ADR-<service>-<nnnn>`), добавить `docs/adr/README.md` с индексом и статусами; записать недостающие ADR: Debezium vs app-relay, `MEME_PUBLISH`, PG+S3 вместо Mongo+ES, отдельная БД hype-news, исключения из observability, выбор микросервисов для команды 5 человек. Владелец: архитектор/тимлид.
9. **Границы зависимостей и Redis:** задокументировать/упростить `ExchangeListingSyncService` (оставить только как reconcile с метрикой и backoff, либо перенести reconcile на exchange-сторону через компактный топик); оформить ADR о разделяемом Redis (namespace, политика деградации, TTL) или разнести инстансы; добавить ArchUnit-тесты на запрет прямых обращений к чужим БД и на использование `contracts` для событий. Владелец: владельцы exchange/memeservice/market-data.
10. **Тестовая база:** тесты для `hype-news`, ClickHouse-контейнер/контракт для `market-data`, Testcontainers Kafka для `memeservice`, автоматизация chaos-сценариев за пределами notification, прогон load-tests с зафиксированными SLO-порогами (p99 матчинга, rps exchange/MM) и сохранением результатов. Владелец: владельцы сервисов + QA-роль команды.

### P2 — Эволюция (после P0/P1)
11. **Ретеншен и стоимость:** TTL/архивация `notification_log`, политика очистки outbox, ретеншен ClickHouse, настройки компакт-топиков, лимиты ресурсов и пиннинг тегов образов в compose.
12. **Безопасность окружения:** убрать анонимный доступ Grafana, вынести секреты из `.env` в docker secrets/минимальные права, проверить, что `debezium-connect` не доступен извне.
13. **Триггер пересмотра топологии:** если проект продолжается вне курса или команда не растёт — оценить консолидацию в 3–4 деплой-юнита (Trading: exchange + market-maker; Content: memeservice + meme-source + hype-news + crowd; Analytics: market-data; Edge: graphql-bff + notification), сохранив Kafka как межмодульный контракт. Зафиксировать в ADR с критериями пересмотра.

---

## 9. Открытые вопросы и пробелы в доказательствах

- **Логи:** ECS-формат подтверждён только для `exchange`; для остальных сервисов структура логов не проверялась (NOT_RUN).
- **ClickHouse:** где и как применяется DDL, есть ли TTL/ретеншен, как тестируется — не подтверждено.
- **`web-ui`:** реальный список прямых вызовов (BFF vs exchange WebSocket) по коду/nginx не проверен.
- **Health/readiness:** наличие и корректность liveness/readiness probes у всех сервисов (в compose healthcheck'и заданы не для всех) — не проверено.
- **Поведение при недоступности Debezium/пересоздании слота:** требует рантайм-эксперимента и postmortem-записи.
- **Судьба load-tests как SLO-ворот:** какие пороги считать pass/fail, где хранить результаты — не определено.

---

## 10. Итог

- **Решено и подтверждено кодом:** БД-ориентированный матчинг exchange, транзакционный outbox-паттерн, идемпотентность/дедупликация уведомлений, fail-open rate limit exchange, DataLoader/таймауты/CB в BFF, широкие property-тесты и load-tests, зрелая внутрисервисная структура пакетов.
- **Требует решения/исправления в первую очередь:** F1 (мёртвые алерты и устаревший ADR про outbox), F2 (contracts подключён у одного сервиса), F4 (два топика листингов), F5 (недоделанный/ненаблюдаемый BFF), F3 (platform baseline: build, security, ADR-гигиена).
- **Общий вердикт:** архитектурный каркас жизнеспособен и не требует переписывания; для превращения его из «демонстрации микросервисов» в управляемую систему нужен платформенный слой (контракты, security, сборка, наблюдаемость) и приведение документации/алертов в соответствие с фактическими решениями.
