# LOLance — техническая спецификация для команды из 5 разработчиков

> Версия 0.1 · основана на ТЗ «MemeX — биржа мемов. Выпускной проект Java-курса» (проект переименован в **LOLance**).
> Цель документа: чтобы каждый из пяти человек мог **параллельно** делать свои сервисы, опираясь только на зафиксированные здесь контракты (Kafka, REST, GraphQL, инфраструктура), а не на готовность чужого кода.

**Что в документе добавлено поверх исходного ТЗ** (решения, без которых контракты не сходятся) отмечено меткой 🆕. Список всех таких допущений — в разделе 19. Если команда не согласна — правим документ до заморозки контрактов, а не в коде.

---

## Содержание

1. [Обзор системы](#1-обзор-системы)
2. [Команда и зоны ответственности](#2-команда-и-зоны-ответственности)
3. [Общие соглашения](#3-общие-соглашения)
3a. [Безопасность (Spring Security)](#3a-безопасность-spring-security) 🆕
4. [Репозиторий и сборка](#4-репозиторий-и-сборка)
5. [Инфраструктура](#5-инфраструктура-никита)
6. [Kafka: топики и схемы событий](#6-kafka-топики-и-схемы-событий)
7. [exchange-service и market-maker (Даник)](#7-exchange-service-и-market-maker-даник)
8. [notification-service (Даник2)](#8-notification-service-даник2)
9. [meme-service и meme-source (Кирилл)](#9-meme-service-и-meme-source-кирилл)
10. [market-data-service (Ренат)](#10-market-data-service-ренат)
11. [crowd-simulator и hype-news (Ренат)](#11-crowd-simulator-и-hype-news-ренат)
12. [graphql-bff (Никита)](#12-graphql-bff-никита)
12a. [web-ui — фронтенд (Даник и Кирилл)](#12a-web-ui--фронтенд-даник-и-кирилл) 🆕
13. [Наблюдаемость](#13-наблюдаемость)
14. [Тестирование](#14-тестирование)
15. [Матрица «граблей»](#15-матрица-граблей)
16. [Хаос-день](#16-хаос-день)
17. [Java 25: где что применяем](#17-java-25-где-что-применяем)
18. [Турнир, бот-стартер, план работ, Definition of Done](#18-турнир-бот-стартер-план-работ-definition-of-done)
19. [Допущения и открытые вопросы](#19-допущения-и-открытые-вопросы)
20. [Критерии оценки → что делает каждый](#20-критерии-оценки--что-делает-каждый)

---

## 1. Обзор системы

LOLance — биржа, где торгуют мемами. Тикер — как у акции (`STONKS`, `SADCAT`; в UI пишется `$STONKS`, **в API и событиях `$` не используется**). Валюта — виртуальные HYP, старт у каждого игрока — 10 000 HYP. Побеждает бот с самым дорогим портфелем в конце 60-минутного турнира.

### 1.1 Жизненный цикл мема

```
MemeSource ──HTTP──► meme-service ──MemeListed──► Kafka[memes] ──► exchange (заводит инструмент, 10 000 акций → market-maker)
                                                                      │
crowd-simulator ──HTTP reactions──► meme-service ──HypeEvent──► Kafka[hype] ──► market-data (индекс хайпа)
                                                                      │
market-maker ◄──── хайп (HTTP/SSE) ◄──── market-data                 │
market-maker / боты ──REST заявки──► exchange ──TradeExecuted──► Kafka[trades] ──► market-data, notification
HypeNews ──HTTP──► meme-service ──NewsPublished──► Kafka[news]; при бане ──MemeDelisted──► Kafka[memes] ──► exchange (закрывает позиции)
notification ──RabbitMQ──► Telegram
Браузер ──► web-ui (SPA + nginx) ──GraphQL (HTTP + WebSocket)──► graphql-bff
graphql-bff ──HTTP──► exchange + market-data + meme-service + notification
```

### 1.2 Сервисы

| # | Сервис | Тип | Стек | Хранилище |
|---|--------|-----|------|-----------|
| 1 | `exchange-service` | основной | Spring MVC + virtual threads, jOOQ, Flyway | PostgreSQL, Redis, Kafka |
| 2 | `meme-service` | основной | Spring MVC, HTTP-клиенты | MongoDB, Elasticsearch, Kafka |
| 3 | `market-data-service` | основной | Spring WebFlux | ClickHouse, Redis, Kafka |
| 4 | `notification-service` | основной | Spring Boot + virtual threads, jOOQ, Flyway | PostgreSQL, RabbitMQ, Kafka |
| 5 | `graphql-bff` | основной | Spring for GraphQL, `@HttpExchange` | — |
| 6 | `market-maker` | вспомогательный | бот поверх публичного API | — |
| 7 | `crowd-simulator` | вспомогательный | Spring Boot (простой) | — |
| 8 | `meme-source` | вспомогательный (внешний мир) | Spring Boot (простой) | in-memory |
| 9 | `hype-news` | вспомогательный (внешний мир) | Spring Boot (простой) | in-memory |
| 10 | `web-ui` 🆕 | фронтенд | React + TypeScript + Vite, nginx | — |

> Фронтенд в исходном ТЗ не обязателен (экраны — GraphiQL, Swagger UI, Grafana). Команда решила делать полноценный UI: он общается **только** с `graphql-bff`. Подробности — [раздел 12a](#12a-web-ui--фронтенд-даник-и-кирилл).

### 1.3 Глоссарий

| Термин | Значение |
|--------|----------|
| **HYP** | виртуальная валюта |
| **minor** 🆕 | минимальная единица денег: `1 minor = 0.01 HYP`. Во **всех** событиях и REST-ответах деньги — целое `long` с суффиксом `Minor` (`priceMinor`, `balanceMinor`). Стартовый баланс = `1_000_000` minor. Никаких `double`/`BigDecimal` в контрактах |
| **Тикер** | `^[A-Z0-9]{2,8}$`, уникален, назначается meme-service при листинге |
| **Игрок (player)** | сущность exchange: человек, бот или служебный market-maker. Один игрок = один API-ключ |
| **Хайп-индекс** | взвешенная сумма реакций в скользящем окне (считает market-data) |
| **Справедливая цена** | цена, вокруг которой market-maker ставит заявки; следует за хайпом |
| **Outbox** | таблица в Postgres exchange, из которой события надёжно уходят в Kafka |
| **DLT / DLQ** | dead-letter topic (Kafka) / dead-letter queue (RabbitMQ) |

---

## 2. Команда и зоны ответственности

| Кто | Сервисы / задачи | Что поставляет остальным (и когда) |
|-----|------------------|-----------------------------------|
| **Даник** | `exchange-service`, `market-maker`, 🆕 `web-ui`: каркас и зона «Биржа» | REST-контракт заявок (день 1), события `trades/orders/players`, API-ключи игроков, `/api/me`, каркас UI (1–2 день), виджеты биржи |
| **Даник2** | `notification-service` (+ Telegram), 🆕 бот-стартер для участников (`Bot.java`) | REST подписок и привязки Telegram (день 1), бот-стартер |
| **Никита** | Инфраструктура (Kafka, Elasticsearch, ClickHouse, Redis, Mongo, Postgres, RabbitMQ, OTel, Prometheus, Grafana, Loki, дашборды, алерты), `graphql-bff`, CI/CD, модуль `contracts`, 🆕 `libs/security-starter` (Spring Security) | `docker-compose.infra.yml` и топики (**день 0–1**, блокирует всех), CI-шаблон, security-starter (**день 1**), дашборды |
| **Кирилл** | `meme-service`, `meme-source`, 🆕 `web-ui`: зона «Лента и вирусность» | `MemeListed/MemeDelisted/HypeEvent/NewsPublished`, REST каталога/поиска/реакций, мок MemeSource, экраны ленты и радара вирусности |
| **Ренат** | `market-data-service`, `crowd-simulator`, `hype-news` | Свечи, хайп-индекс, SSE, лидерборд, управляемый мок HypeNews |

### 2.1 Матрица зависимостей (кто кого вызывает)

| Потребитель ↓ / Поставщик → | exchange | meme-service | market-data | meme-source | hype-news | Kafka |
|---|---|---|---|---|---|---|
| **exchange** | — | — (опц. ★ enrich) | — (опц. ★ enrich) | | | consume `memes`; produce `trades,orders,players` |
| **meme-service** | | — | | HTTP | HTTP | produce `memes,hype,news` |
| **market-data** | HTTP (только reconcile) | | — | | | consume `trades,hype,players` |
| **notification** | HTTP `/api/me` | | | | | consume `trades,news` |
| **graphql-bff** | HTTP | HTTP | HTTP/SSE | | | — |
| **market-maker** | HTTP (REST заявок) | | HTTP/SSE (хайп) | | | — |
| **crowd-simulator** | | HTTP (реакции) | | | | consume `memes` |
| **hype-news** | | | | HTTP (опц., список мемов) | | — |
| **web-ui** 🆕 | | | | HTTP `/images/*` (через nginx) | | — |

> 🆕 `graphql-bff` дополнительно вызывает **notification-service** (подписки и привязка Telegram для экрана «Уведомления»). `web-ui` ходит за данными **только** в `graphql-bff`; `/images/*` проксируется nginx-ом на meme-source.

### 2.2 Как работать параллельно (главное правило)

1. **Контракт первым.** События — Java-records в модуле `contracts`, REST — OpenAPI в `contracts/openapi/`. Меняется контракт — PR в `contracts`, который обязан одобрить хотя бы один потребитель.
2. **Каждый владелец публикует заглушки** своего API в `contracts/stubs/<service>/` (WireMock-маппинги) и **примеры событий** в `contracts/fixtures/events/*.json`. Потребитель разрабатывается и тестируется против них, не дожидаясь реального сервиса.
3. **Kafka-события можно «вбросить» руками** (`kafka-ui` или скрипт `scripts/publish-fixture.sh <topic> <fixture>`), поэтому consumer-сервисы живут без producer-сервисов.
4. **Никто не ходит в чужую БД.** Только API и Kafka.
5. Каждый PR ревьюит **не владелец сервиса** (требование ТЗ). Предлагаемые пары ревью: Даник↔Даник2, Никита↔Ренат, Кирилл↔Даник.

### 2.3 Замечания по нагрузке

- **Никита** — узкое место на старте: пока нет `docker-compose.infra.yml`, остальные не могут запускать интеграционные тесты локально. Приоритет №1 для него — инфраструктура и `contracts` (раздел 5.6, «День 0»). До готовности остальные работают на Testcontainers.
- **Даник** — самый сложный сервис (exchange). Market-maker вынесен в отдельный лёгкий модуль и стартует только после готовности `POST /api/orders` — до этого он пишется против заглушки.
- **Ренат** — три сервиса, но `crowd-simulator` и `hype-news` — по сути «генераторы с ручками». Основной вес — `market-data`.
- **Риск по нагрузке у Даника:** exchange + market-maker + каркас web-ui + зона «Биржа». Если не успевает — в первую очередь отдаём Даник2 market-maker (отдельный процесс поверх публичного API) и/или экран «Уведомления»; решение за командой. У Кирилла: meme-service + meme-source + зона «Лента и вирусность».
- **Даник2** (notification) также делает бот-стартер (`Bot.java`) и общий набор Gatling-сценариев вместе с Даником (exchange) и Никитой (общие). Никита — CI/CD, дашборды и security-starter; остальные дежурят по очереди на деплое (в ТЗ: «CI, деплой и дашборды — по очереди»).
- **web-ui** можно начинать с первого дня на моках из GraphQL-схемы (12a.9): ему не нужен ни один работающий бэкенд-сервис, только `contracts/graphql/schema.graphqls` от Никиты.

---

## 3. Общие соглашения

### 3.1 Именование и форматы

| Тема | Правило |
|------|---------|
| JSON | `camelCase`, enum — `UPPER_SNAKE_CASE`, неизвестные поля **игнорируются** потребителем (`FAIL_ON_UNKNOWN_PROPERTIES=false`) |
| Время | ISO-8601 UTC с `Z`, тип `Instant` (`2026-12-09T10:15:30.123Z`) |
| ID | UUID (рекомендуется v7) в строковом виде |
| Деньги | `long`, minor (см. глоссарий) |
| Количество акций | `long ≥ 1` |
| Пагинация | `page` (с 0), `size` (по умолчанию 20, максимум 100); ответ `{items, page, size, total}` |
| Ошибки REST | RFC 9457 `application/problem+json` с дополнительными полями `code` и `traceId` |
| Версии API | префикс `/api` без версии; ломающие изменения — только через PR в `contracts` |

Формат ошибки:

```json
{
  "type": "about:blank",
  "title": "Insufficient funds",
  "status": 422,
  "code": "INSUFFICIENT_FUNDS",
  "detail": "Need 50000 minor, available 12000",
  "traceId": "4bf92f3577b34da6a3ce929d0e0e4736"
}
```

### 3.2 Аутентификация и авторизация

Все сервисы с HTTP-API защищены **Spring Security**; общие фильтры и обработчики — в `libs/security-starter`. Полное описание, матрица доступа и правила — в [разделе 3a](#3a-безопасность-spring-security). Кратко:

| Субъект | Как идентифицируется | Роль |
|---------|---------------------|------|
| Игрок / бот | `X-API-Key: <ключ>` (выдаёт exchange) | `PLAYER` |
| Market-maker | `X-API-Key` игрока `kind=MARKET_MAKER` | `MARKET_MAKER` (+ `PLAYER`) |
| Сервис → сервис | `X-Internal-Token` (env `INTERNAL_TOKEN`) | `INTERNAL` |
| Ведущий / админ | `X-Admin-Token` (env `ADMIN_TOKEN`) | `ADMIN` |
| Зритель | без заголовков | только публичное чтение (3a.3) |

Swagger UI открыт без ключа (кроме турнирного стенда по решению команды).

### 3.3 Стандартные эндпоинты каждого сервиса

| Путь | Назначение |
|------|-----------|
| `GET /actuator/health` (+ `/liveness`, `/readiness`) | health |
| `GET /actuator/prometheus` | метрики для Prometheus |
| `GET /swagger-ui.html`, `/v3/api-docs` | OpenAPI (кроме graphql-bff — там GraphiQL `/graphiql`) |

### 3.4 Конфигурация и окружение

- Конфиг — `application.yml` + переменные окружения (`SPRING_...` или собственные, см. раздел каждого сервиса). Секреты — только env.
- `spring.application.name` = имя сервиса из таблицы 1.2 (используется в метриках, трейсах, логах).
- Порты на хосте и DNS-имена в compose — раздел 5.2.
- Профили: `local` (сервис на хосте, инфра в compose), `docker` (всё в compose), `test`.

### 3.5 Kafka-конвенции (кратко; подробности в разделе 6)

- Сериализация — JSON (Jackson), без type-headers; тип определяется топиком и заголовком `event-type`.
- Ключ сообщения — тикер (если не указано иное). **Один тикер всегда в одной партиции.**
- Каждое событие содержит `eventId` (UUID) — по нему идёт дедупликация у потребителей.
- Producer: `acks=all`, `enable.idempotence=true`. Consumer: `enable.auto.commit=false`, `auto.offset.reset=earliest`, `group.id=<service-name>`.
- Ошибка обработки → 3 ретрая (backoff 1s/2s/4s) → `<topic>.DLT`. Десериализация — через `ErrorHandlingDeserializer`.

---

## 3a. Безопасность (Spring Security) 🆕

Во всех сервисах с HTTP-API (exchange, meme-service, market-data, notification, graphql-bff, а также админ-ручки вспомогательных сервисов) безопасность реализуется на **Spring Security**. Общий код живёт в модуле `libs/security-starter` (владелец — Никита); интеграция в свой сервис и матрица доступа — обязанность владельца сервиса.

### 3a.1 Модель субъектов

| Субъект | Идентификация | Роль (authority) | Где используется |
|---------|---------------|------------------|------------------|
| Игрок / бот | `X-API-Key: <ключ>` | `ROLE_PLAYER` | публичное API игроков |
| Market-maker | `X-API-Key` игрока `kind=MARKET_MAKER` | `ROLE_MARKET_MAKER` + `ROLE_PLAYER` | повышенный лимит заявок |
| Сервис → сервис | `X-Internal-Token: <INTERNAL_TOKEN>` | `ROLE_INTERNAL` | `/internal/**`, закрытая ручка реакций |
| Ведущий / админ | `X-Admin-Token: <ADMIN_TOKEN>` | `ROLE_ADMIN` | все `/admin/**` |
| Зритель | без заголовков | `ROLE_ANONYMOUS` | публичное чтение (лента, рынок, лидерборд) |

Сессий и cookie нет: **stateless**, поэтому CSRF отключён (обоснование — в ADR Никиты), форм-логина и HTTP Basic нет.

### 3a.2 Общий стартер `libs/security-starter` (Никита)

| Компонент | Что делает |
|-----------|-----------|
| `ApiKeyAuthenticationFilter` (MVC) / `ApiKeyAuthenticationWebFilter` (WebFlux) | читает `X-API-Key`, вызывает `ApiKeyVerifier`, кладёт `PlayerPrincipal(playerId, displayName, kind)` в `SecurityContext` |
| `ApiKeyVerifier` (SPI) | реализация `local` — поиск по хэшу в БД (**только exchange**); реализация `introspect` — `GET exchange /api/me` с кэшем Caffeine (TTL 60 с, негативный кэш 5 с) — для notification, graphql-bff, market-data, meme-service |
| `StaticTokenFilter` | проверяет `X-Internal-Token` / `X-Admin-Token`, сравнение **за константное время** (`MessageDigest.isEqual`), выдаёт `ROLE_INTERNAL` / `ROLE_ADMIN` |
| `ProblemAuthenticationEntryPoint` / `ProblemAccessDeniedHandler` | `401` / `403` в формате `application/problem+json` (раздел 3.1), `code`: `UNAUTHORIZED` / `FORBIDDEN`, без стек-трейсов |
| Заголовки безопасности | `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, `Cache-Control: no-store` для API |
| Метрики и MDC | `security_auth_failures_total{service,reason}`; `playerId` в MDC логов (ключ не логируется) |

Настройки стартера:

```yaml
lolance.security:
  api-key:
    mode: introspect            # local (exchange) | introspect | disabled (только тесты)
    exchange-url: ${EXCHANGE_URL:http://exchange:8081}
    require: false              # true → защищённые пути требуют ключ (см. матрицу 3a.3)
    cache-ttl: 60s
  internal-token: ${INTERNAL_TOKEN}
  admin-token: ${ADMIN_TOKEN}
  cors.allowed-origins: []      # в профиле local: http://localhost:5173
```

Шаблон цепочки для сервиса (Spring MVC; для WebFlux — `SecurityWebFilterChain` и те же правила):

```java
@Configuration
@EnableMethodSecurity
class SecurityConfig {
    @Bean
    SecurityFilterChain chain(HttpSecurity http, ApiKeyAuthenticationFilter apiKey, StaticTokenFilter tokens,
                              ProblemAuthenticationEntryPoint entryPoint, ProblemAccessDeniedHandler denied) throws Exception {
        return http
            .csrf(AbstractHttpConfigurer::disable)                         // нет cookie-сессий
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .httpBasic(AbstractHttpConfigurer::disable)
            .formLogin(AbstractHttpConfigurer::disable)
            .addFilterBefore(tokens, UsernamePasswordAuthenticationFilter.class)
            .addFilterAfter(apiKey, StaticTokenFilter.class)
            .authorizeHttpRequests(a -> a
                .requestMatchers("/actuator/health/**", "/actuator/prometheus",
                                 "/swagger-ui/**", "/v3/api-docs/**").permitAll()
                .requestMatchers("/admin/**").hasRole("ADMIN")
                .requestMatchers("/internal/**").hasRole("INTERNAL")
                .requestMatchers("/api/**").hasAnyRole("PLAYER", "MARKET_MAKER")   // у каждого сервиса свои исключения — 3a.3
                .anyRequest().denyAll())                                       // всё остальное закрыто по умолчанию
            .exceptionHandling(e -> e.authenticationEntryPoint(entryPoint).accessDeniedHandler(denied))
            .build();
    }
}
```

### 3a.3 Матрица доступа по сервисам

| Сервис | Публично (без ключа) | Только `PLAYER` / `MARKET_MAKER` | `INTERNAL` | `ADMIN` | Режим ключа |
|--------|---------------------|----------------------------------|-----------|---------|-------------|
| **exchange** | health, prometheus, swagger | весь `/api/**` | `/internal/**` (reconcile) | `/admin/players`, `rotate-key` | `local` |
| **notification** | health, prometheus, swagger | весь `/api/**` | — | `/admin/dlq`, `/admin/digest/run` | `introspect` |
| **market-data** | `GET /api/**` (котировки, свечи, хайп, SSE, лидерборд) | — (если `require=true`, то весь `/api/**`) | — | `/admin/leaderboard/reconcile` | `introspect` |
| **meme-service** | `GET /api/**` (каталог, поиск, комментарии, новости) | — | `POST /api/memes/*/reactions` при `meme.reactions.require-token=true` | `/admin/**` | `introspect` |
| **graphql-bff** | публичные поля: `memes`, `meme`, `search`, `suggest`, `candles`, `topMovers`, `hypeSeries`, `news`, `leaderboard`, подписки `quotes`, `hypeUpdates` | `me`, `orderBook`, `recentTrades`, `notifications`, все мутации (`@PreAuthorize("hasRole('PLAYER')")` на резолверах) | — | — | `introspect` |
| **crowd-simulator** | health | — | — | `/admin/**` | — |
| **meme-source** | `GET /api/**`, `/images/**` (внешний мир) | — | — | `/admin/**` | — |
| **hype-news** | `GET /api/news` (внешний мир) | — | — | `/admin/**` | — |
| **web-ui (nginx)** | всё приложение | — | — | `/host/` — basic auth nginx | — |

Правила матрицы:

- **Default deny:** не перечисленный путь закрыт (`anyRequest().denyAll()`).
- Публичность — осознанное решение для **зрителей** (лента, рынок, лидерборд) и для «внешнего мира» (meme-source, hype-news — это имитация чужих API). Всё, что меняет состояние или раскрывает данные игрока, требует роли.
- На турнирном стенде при необходимости включается `require=true` для market-data (защита аналитики от анонимного спама) — открытый вопрос 3 в разделе 19.
- Игрок видит только **свои** данные: идентификатор берётся из `PlayerPrincipal`, а не из параметров запроса (защита от IDOR). `GET/DELETE /api/orders/{id}` чужой заявки → `404`, а не `403`.
- Ручка реакций meme-service не входит в «публичное API для ботов» из ТЗ (боты: REST заявок, SSE, аналитика, поиск); на турнире она закрыта токеном `INTERNAL` — реакции ставят только crowd-simulator и bff.

### 3a.4 API-ключи игроков (владелец — Даник)

| Тема | Правило |
|------|---------|
| Формат | `lol_<env>_<32 случайных байта, base64url>`, генерируется `SecureRandom` |
| Хранение | только `SHA-256(ключ)` в `api_keys.key_hash` + `key_prefix` (первые 8 символов — для поиска в логах); сам ключ не хранится |
| Выдача | `POST /admin/players` → ключ показывается **один раз** |
| Ротация | `POST /admin/players/{playerId}/rotate-key` 🆕: новый ключ выдаётся, старый отзывается (`revoked=true`) |
| Отзыв | действует сразу в exchange; в остальных сервисах — с задержкой до TTL кэша (60 с), это допустимо и записывается в ADR |
| Логи | ключ **никогда** не пишется в лог, трейс и метрики; в логах только `key_prefix` и `playerId` |
| Лимитер | считает по `playerId` после аутентификации (раздел 7.3) |

### 3a.5 Служебные токены и секреты

| Секрет | Кто использует |
|--------|----------------|
| `INTERNAL_TOKEN` | bff и crowd-simulator → meme-service (реакции); market-data → exchange (`/internal/reconcile`) |
| `ADMIN_TOKEN` | админ-ручки всех сервисов; nginx-проксирование панели ведущего |
| `BOOTSTRAP_MM_API_KEY` / `MM_API_KEY` | exchange (создание MM-игрока) / market-maker |
| `TELEGRAM_BOT_TOKEN` | notification-service |
| Пароли Postgres / Mongo / RabbitMQ / ClickHouse | сервисы-владельцы |

Секреты — только через env / `.env` (в `.gitignore`); в репо лежит `.env.example` с заглушками. В логи и в `/actuator/env` секреты не попадают (`management.endpoint.env.show-values=never`, actuator открывает только `health` и `prometheus`). Внутри сети compose трафик между сервисами без TLS (учебный стенд); ★ — SASL для Kafka, TLS на nginx.

### 3a.6 GraphQL, WebSocket, SSE

- **GraphQL по HTTP:** обычная цепочка Spring Security + `@PreAuthorize` на резолверах. Анонимный запрос на защищённое поле → `errors[].extensions.code = UNAUTHORIZED`, а публичные поля того же запроса возвращаются (частичный ответ).
- **WebSocket (подписки):** браузер не может задать заголовки, поэтому ключ передаётся в `connection_init` (`{"X-API-Key": "..."}`); `WebSocketGraphQlInterceptor` аутентифицирует соединение. Публичные подписки (`quotes`, `hypeUpdates`) доступны и без ключа.
- **SSE market-data:** `EventSource` в браузере заголовки задать не может — UI использует подписки bff, а не SSE напрямую; боты читают SSE с заголовком `X-API-Key` (HTTP-клиент).
- **GraphiQL** включён только в профилях `local`/`docker`-dev; на турнирном стенде выключен (`spring.graphql.graphiql.enabled=false`).

### 3a.7 Минимальные меры (чек-лист)

- Валидация входа (`@Valid`, Bean Validation) на всех публичных ручках; размеры тел запросов ограничены.
- Ошибки — `problem+json` без стек-трейсов и внутренних деталей.
- CORS — выключен; в профиле `local` — только `http://localhost:5173`.
- nginx web-ui: CSP, `X-Content-Type-Options`, `X-Frame-Options`, `Referrer-Policy`; `/host/` — basic auth; ★ `limit_req` по IP на `/graphql`.
- CI: проверка зависимостей (OWASP dependency-check или Trivy для образов) — ★, но желательно.
- Контейнеры запускаются не от root; образы без лишних пакетов.

### 3a.8 Тесты безопасности

`spring-security-test` + интеграционные тесты. Обязательные сценарии у каждого сервиса по своей строке матрицы 3a.3:

1. `401` без ключа и с неверным/отозванным ключом; `403` при роли `PLAYER` на `/admin/**` и `/internal/**`.
2. Admin/Internal-токены принимаются, неверный токен → `401` (в тесте на сравнение за константное время — проверяется использование `MessageDigest.isEqual`).
3. Игрок не видит и не отменяет чужие заявки (`404`).
4. Ключ не попадает в логи (проверка перехватом лог-вывода).
5. exchange: 100 параллельных заявок от **неаутентифицированного** клиента не доходят до лимитера и стакана (все `401`).
6. bff: аноним видит публичные поля, `me`/мутации → `UNAUTHORIZED`; WebSocket с ключом и без.

### 3a.9 Метрики и аудит

`security_auth_failures_total{service,reason=missing|invalid|revoked|forbidden}`; каждый вызов `/admin/**` пишется в структурный лог (`event=admin_call`, `path`, `ts`, `traceId`, без токена). Алерт — всплеск `401/403` (раздел 13.5).

---

## 4. Репозиторий и сборка

Монорепозиторий (🆕 решение для скорости; если нужен polyrepo — договориться сразу):

```
lolance/
├── contracts/                      # общий модуль (Java-библиотека, без Spring)
│   ├── src/main/java/io/lolance/contracts/
│   │   ├── events/                 # records событий Kafka
│   │   ├── dto/                    # общие DTO (опционально)
│   │   └── Topics.java             # константы имён топиков и consumer-групп
│   ├── openapi/                    # exchange.yaml, meme-service.yaml, market-data.yaml,
│   │                               # notification.yaml, meme-source.yaml, hype-news.yaml
│   ├── graphql/schema.graphqls     # схема bff (+ stubs/graphql — моки для web-ui)
│   ├── fixtures/events/*.json      # примеры событий для тестов и ручного вброса
│   └── stubs/<service>/            # WireMock-маппинги для потребителей
├── libs/
│   └── security-starter/           # Spring Security: общий стартер (раздел 3a)
├── services/
│   ├── exchange-service/
│   ├── meme-service/
│   ├── market-data-service/
│   ├── notification-service/
│   ├── graphql-bff/
│   ├── market-maker/
│   ├── crowd-simulator/
│   ├── meme-source/
│   ├── hype-news/
│   └── web-ui/                     # React + TS + Vite, Dockerfile (node → nginx), nginx.conf
├── bot-starter/Bot.java            # один файл, `java Bot.java`
├── load-tests/                     # Gatling (Java DSL)
├── deploy/
│   ├── docker-compose.infra.yml    # только инфраструктура (для разработки)
│   ├── docker-compose.yml          # всё: инфраструктура + сервисы
│   ├── kafka/create-topics.sh
│   ├── postgres/init.sql
│   ├── otel-collector.yaml · prometheus.yml · loki.yaml · tempo.yaml
│   └── grafana/{provisioning,dashboards}/
├── docs/
│   ├── adr/NNNN-title.md           # ADR: контекст / решение / что отвергли
│   └── postmortems/
├── scripts/
└── .github/workflows/ci.yml
```

**Сборка:** Gradle (Kotlin DSL) multi-module, Java 25 toolchain (🆕 по умолчанию; Maven допустим, если все согласны). Preview-фичи (Structured Concurrency) — `--enable-preview` включается **только** в модулях, которые их используют.

**Правила веток:** trunk-based, короткие ветки `feat/<service>-<что>`, PR → `main`, squash merge. CI на каждый PR и на каждый merge в `main`: сборка, тесты, образ в registry (только на `main`).

**Модуль `contracts`:**
- публикуется как Gradle-модуль (project dependency), версионирование не нужно;
- зависимостей — только Jackson-аннотации (по необходимости) и `jakarta.validation`;
- любой record события обязан иметь JSON-пример в `fixtures/events/` и тест на сериализацию-десериализацию (round-trip).

---

## 5. Инфраструктура (Никита)

### 5.1 Состав compose

`deploy/docker-compose.infra.yml` (запуск: `docker compose -f deploy/docker-compose.infra.yml up -d`):

| Компонент | Образ (ориентир) | Заметки |
|-----------|-----------------|---------|
| PostgreSQL 17 | `postgres:17` | БД `exchange`, `notification` (init.sql), пользователи по сервису |
| MongoDB 8 | `mongo:8` | БД `memes` |
| Redis 7 | `redis:7` | один инстанс, ключи по префиксам (5.4) |
| Kafka (KRaft, без ZooKeeper) | `apache/kafka` | два listener-а: для контейнеров и для хоста |
| Kafka UI | `provectuslabs/kafka-ui` | вброс сообщений, просмотр DLT |
| RabbitMQ 4 + management | `rabbitmq:4-management` | топология создаёт notification-service (5.5) |
| Elasticsearch 8 | `elasticsearch:8.x` | single-node, security off, плагин `analysis-icu` не обязателен |
| ClickHouse | `clickhouse/clickhouse-server` | БД `marketdata` |
| OpenTelemetry Collector | `otel/opentelemetry-collector-contrib` | принимает OTLP, раздаёт в Tempo (трейсы) |
| Tempo | `grafana/tempo` | хранилище трейсов |
| Prometheus | `prom/prometheus` | scrape `/actuator/prometheus` всех сервисов |
| Loki + Alloy (или Promtail) | `grafana/loki`, `grafana/alloy` | сбор stdout-логов контейнеров |
| Grafana | `grafana/grafana` | provisioning datasources и дашбордов из репо |

`deploy/docker-compose.yml` = infra + все 10 сервисов (включая `web-ui`) (`build:` из репо или `image:` из registry) + healthcheck-и + `depends_on: condition: service_healthy`. **Цель — `docker compose up` поднимает всё с нуля одной командой** (критерий «Деплой»).

### 5.2 Порты и DNS-имена

| Что | DNS в compose | Порт в сети compose | Порт на хосте |
|-----|---------------|---------------------|---------------|
| graphql-bff | `graphql-bff` | 8080 | 8080 |
| web-ui 🆕 | `web-ui` | 80 | 8000 (dev-сервер Vite — 5173) |
| exchange-service | `exchange` | 8081 | 8081 |
| meme-service | `meme-service` | 8082 | 8082 |
| market-data-service | `market-data` | 8083 | 8083 |
| notification-service | `notification` | 8084 | 8084 |
| crowd-simulator | `crowd-simulator` | 8090 | 8090 |
| meme-source | `meme-source` | 8091 | 8091 |
| hype-news | `hype-news` | 8092 | 8092 |
| market-maker | `market-maker` | 8093 | 8093 (только actuator) |
| PostgreSQL | `postgres` | 5432 | 5432 |
| MongoDB | `mongo` | 27017 | 27017 |
| Redis | `redis` | 6379 | 6379 |
| Kafka | `kafka` | 19092 (внутри) | 9092 (с хоста) |
| Kafka UI | `kafka-ui` | 8080 | 8089 |
| RabbitMQ | `rabbitmq` | 5672 / 15672 | 5672 / 15672 |
| Elasticsearch | `elasticsearch` | 9200 | 9200 |
| ClickHouse | `clickhouse` | 8123 (HTTP) / 9000 | 8123 / 9000 |
| OTel Collector | `otel-collector` | 4317 (gRPC) / 4318 (HTTP) | 4317 / 4318 |
| Tempo | `tempo` | 3200 | 3200 |
| Prometheus | `prometheus` | 9090 | 9090 |
| Loki | `loki` | 3100 | 3100 |
| Grafana | `grafana` | 3000 | 3000 |

Когда сервис запущен на хосте (профиль `local`), он обращается к инфре по `localhost:<порт хоста>`, к Kafka — `localhost:9092`.

### 5.3 Базы данных

| Сервис | Хранилище | Имя | Владелец схемы |
|--------|-----------|-----|----------------|
| exchange | PostgreSQL | `exchange` | Flyway, Даник |
| notification | PostgreSQL | `notification` | Flyway, Даник2 |
| meme-service | MongoDB | `memes` | Кирилл |
| meme-service | Elasticsearch | индекс `memes-v1` (alias `memes`) | Кирилл |
| market-data | ClickHouse | `marketdata` | Ренат (DDL-скрипты в `services/market-data-service/src/main/resources/clickhouse/`) |

### 5.4 Redis: пространство ключей

| Префикс | Кто | Назначение |
|---------|-----|-----------|
| `rl:{apiKeyHash}` | exchange | лимитер заявок (10 rps) |
| `quotes:{ticker}` | market-data | Pub/Sub-канал котировок (SSE-рассылка) |
| `hype:{ticker}:{window}` | market-data | кэш хайп-индекса (TTL 5 с) |
| `lb:portfolio` | market-data | sorted set лидерборда |
| `lb:player:{playerId}:*` | market-data | кэш/позиции игрока для лидерборда |

Правило: нельзя использовать чужой префикс. Redis общий → его отказ ломает и лимитер, и SSE (отдельный сценарий хаос-дня).

### 5.5 RabbitMQ

Топологию (exchange-ы, очереди, DLX) **объявляет сам notification-service** при старте (`RabbitAdmin`), описание — в разделе 8.4. Инфраструктура даёт только брокер, vhost `/` и пользователя `lolance`/`lolance`.

### 5.6 Kafka: создание топиков

Топики создаёт `deploy/kafka/create-topics.sh` (идемпотентный, запускается init-контейнером). Автосоздание топиков **выключено** (чтобы опечатка не плодила топики).

| Топик | Партиций | Ключ | Retention | Cleanup |
|-------|:--------:|------|-----------|---------|
| `memes` | 3 | `ticker` | 7d | delete |
| `hype` | 3 | `ticker` | 1d | delete |
| `trades` | 3 | `ticker` | 7d | delete |
| `orders` | 3 | `ticker` | 7d | delete |
| `news` | 3 | `ticker` (или `newsId`, если тикера нет) | 7d | delete |
| `players` 🆕 | 1 | `playerId` | — | **compact** |
| `<topic>.DLT` для каждого | 1 | как у исходного | 14d | delete |

Replication factor = 1 (один брокер), `min.insync.replicas=1`. Для хаос-дня Kafka должна быть **останавливаемой** одним `docker compose stop kafka`.

### 5.7 «День 0» — что Никита обязан сделать первым

| # | Артефакт | Кого разблокирует |
|---|----------|-------------------|
| 1 | `docker-compose.infra.yml` + `create-topics.sh` + Kafka UI | все |
| 2 | Модуль `contracts` со всеми records из раздела 6 + `Topics.java` + фикстуры | все |
| 3 | Скелет Gradle multi-module + шаблон Spring Boot сервиса (actuator, OTel, JSON-логи, Dockerfile) — копируется каждым | все |
| 3a | `libs/security-starter` (Spring Security: фильтры ключа и токенов, `problem+json` для 401/403, заголовки) и шаблон `SecurityFilterChain` — раздел 3a | все, у кого есть HTTP-API |
| 4 | CI: сборка + тесты на PR | все |
| 5 | OpenAPI-скелеты из разделов 7–11 (пустые схемы с путями) | потребители |
| 6 | Prometheus + Grafana + Loki + Tempo + collector, пустой общий дашборд | наблюдаемость |

**Шаблон сервиса (минимум):** зависимости `spring-boot-starter-actuator`, `micrometer-registry-prometheus`, `micrometer-tracing-bridge-otel`, `opentelemetry-exporter-otlp`, структурные JSON-логи (`logging.structured.format.console=logstash` или ecs), `Dockerfile` на слоистом jar / Buildpacks.

---

## 6. Kafka: топики и схемы событий

Источник истины — Java-records в `io.lolance.contracts.events`. Ниже — канонические определения. Все события содержат `eventId`, `occurredAt`, `schemaVersion` (сейчас `1`).

### 6.1 Карта топиков

| Топик | Продюсер | Консьюмеры (group = имя сервиса) | События |
|-------|----------|----------------------------------|---------|
| `memes` | meme-service | exchange, crowd-simulator | `MemeListed`, `MemeDelisted` |
| `hype` | meme-service | market-data | `HypeEvent` |
| `trades` | exchange (outbox) | market-data, notification | `TradeExecuted` |
| `orders` | exchange (outbox) | (аудит, дашборды; опц. notification) | `OrderPlaced`, `OrderCancelled` |
| `news` | meme-service | notification | `NewsPublished` |
| `players` 🆕 | exchange (outbox) | market-data | `PlayerRegistered` |

В одном топике могут быть несколько типов событий (`memes`, `orders`) — различаются заголовком `event-type` (имя record-класса). Консьюмер обязан **игнорировать незнакомые `event-type`** (не отправлять в DLT).

### 6.2 Заголовки Kafka-сообщения

| Заголовок | Значение |
|-----------|----------|
| `event-type` | `TradeExecuted`, `MemeListed`, … |
| `traceparent` | W3C trace context (для сквозного трейса; для exchange берётся из колонки `trace_context` outbox-строки, **не** из потока, публикующего outbox) |
| `schema-version` | `1` |

### 6.3 Records

```java
package io.lolance.contracts.events;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface MemexEvent {
    UUID eventId();
    Instant occurredAt();
    int schemaVersion();
}

// ───────── topic: memes (key = ticker) ─────────
public record MemeListed(
        UUID eventId, Instant occurredAt, int schemaVersion,
        UUID memeId, String ticker, String title, String imageUrl,
        List<String> tags,
        long initialPriceMinor,     // стартовая цена, по умолчанию 1000 (= 10.00 HYP)
        long totalShares            // всегда 10_000
) implements MemexEvent {}

public record MemeDelisted(
        UUID eventId, Instant occurredAt, int schemaVersion,
        UUID memeId, String ticker,
        DelistReason reason,        // BANNED | MANUAL
        UUID newsId                 // новость-причина, может быть null
) implements MemexEvent {}
public enum DelistReason { BANNED, MANUAL }

// ───────── topic: hype (key = ticker) ─────────
public record HypeEvent(
        UUID eventId, Instant occurredAt, int schemaVersion,
        UUID memeId, String ticker,
        ReactionType reactionType,  // VIEW | LIKE | REPOST
        long count,                 // пачка реакций ≥ 1
        String source               // "crowd-simulator" | "api" | ...
) implements MemexEvent {}
public enum ReactionType { VIEW, LIKE, REPOST }

// ───────── topic: news (key = ticker, либо newsId) ─────────
public record NewsPublished(
        UUID eventId, Instant occurredAt, int schemaVersion,
        UUID newsId, UUID memeId, String ticker,   // memeId/ticker могут быть null (общая новость)
        NewsType newsType,          // BANNED | TRENDING | MENTIONED
        String headline,
        Instant publishedAt
) implements MemexEvent {}
public enum NewsType { BANNED, TRENDING, MENTIONED }

// ───────── topic: trades (key = ticker) ─────────
public record TradeExecuted(
        UUID eventId, Instant occurredAt, int schemaVersion,
        UUID tradeId,
        long sequence,              // монотонный номер сделки В РАМКАХ тикера (для проверки порядка)
        String ticker,
        long priceMinor,            // цена исполнения = цена стоящей (resting) заявки
        long quantity,
        UUID buyerId, UUID sellerId,
        UUID buyOrderId, UUID sellOrderId,   // для DELISTING_SETTLEMENT — null у стороны SYSTEM
        Side aggressorSide,         // BUY | SELL — кто пришёл вторым
        TradeKind kind              // MATCH | DELISTING_SETTLEMENT
) implements MemexEvent {}
public enum Side { BUY, SELL }
public enum TradeKind { MATCH, DELISTING_SETTLEMENT }

// ───────── topic: orders (key = ticker) ─────────
public record OrderPlaced(
        UUID eventId, Instant occurredAt, int schemaVersion,
        UUID orderId, UUID playerId, String ticker,
        Side side, OrderType type,  // LIMIT | MARKET
        long quantity,
        Long priceMinor             // null для MARKET
) implements MemexEvent {}
public enum OrderType { LIMIT, MARKET }

public record OrderCancelled(
        UUID eventId, Instant occurredAt, int schemaVersion,
        UUID orderId, UUID playerId, String ticker,
        long remainingQuantity,
        CancelReason reason         // USER | DELISTED | MARKET_REMAINDER | SYSTEM
) implements MemexEvent {}
public enum CancelReason { USER, DELISTED, MARKET_REMAINDER, SYSTEM }

// ───────── topic: players (key = playerId, compacted) ─────────
public record PlayerRegistered(
        UUID eventId, Instant occurredAt, int schemaVersion,
        UUID playerId, String displayName,
        PlayerKind kind,            // HUMAN | BOT | MARKET_MAKER
        long initialBalanceMinor
) implements MemexEvent {}
public enum PlayerKind { HUMAN, BOT, MARKET_MAKER }
```

### 6.4 Примеры (лежат в `fixtures/events/`)

```json
// TradeExecuted
{
  "eventId": "0192f4a1-7a10-7c11-9d3e-1f0c2a9b7e01",
  "occurredAt": "2026-12-09T10:15:30.123Z",
  "schemaVersion": 1,
  "tradeId": "0192f4a1-7a10-7c11-9d3e-1f0c2a9b7e02",
  "sequence": 4812,
  "ticker": "STONKS",
  "priceMinor": 1250,
  "quantity": 40,
  "buyerId": "0192f4a0-0000-7000-8000-00000000b0b1",
  "sellerId": "0192f4a0-0000-7000-8000-0000000000aa",
  "buyOrderId": "0192f4a1-7a10-7c11-9d3e-1f0c2a9b7e03",
  "sellOrderId": "0192f4a1-7a10-7c11-9d3e-1f0c2a9b7e04",
  "aggressorSide": "BUY",
  "kind": "MATCH"
}
```

```json
// MemeListed
{
  "eventId": "…", "occurredAt": "2026-12-09T10:00:00Z", "schemaVersion": 1,
  "memeId": "0192f4a1-0000-7000-8000-0000000000e1",
  "ticker": "STONKS",
  "title": "Stonks Guy",
  "imageUrl": "/images/stonks.jpg",
  "tags": ["finance", "classic"],
  "initialPriceMinor": 1000,
  "totalShares": 10000
}
```

### 6.5 Гарантии и правила для продюсеров и консьюмеров

| Правило | Кто обязан |
|---------|-----------|
| События одного тикера публикуются с ключом = `ticker`; порядок по тикеру сохраняется | все продюсеры |
| События `trades/orders/players` публикуются **только** через transactional outbox | exchange |
| Консьюмер идемпотентен: повторная доставка не меняет результат (дедуп по `eventId`/`tradeId`) | все консьюмеры |
| Ядовитое сообщение → `<topic>.DLT`, обработка продолжается, лаг не растёт | все консьюмеры |
| Сообщение содержит все данные для обработки; консьюмер не ходит за ними в сервис-продюсер | все |
| Добавление поля в record — допустимо (обратно совместимо). Удаление/переименование — только через PR в `contracts` с аппрувом всех потребителей | владелец топика |

Конфигурация Spring Kafka (общая, лежит в шаблоне сервиса):

```yaml
spring.kafka:
  bootstrap-servers: ${KAFKA_BOOTSTRAP:localhost:9092}
  producer: { acks: all, properties: { enable.idempotence: true } }
  consumer:
    enable-auto-commit: false
    auto-offset-reset: earliest
    key-deserializer: org.apache.kafka.common.serialization.StringDeserializer
    value-deserializer: org.springframework.kafka.support.serializer.ErrorHandlingDeserializer
    properties:
      spring.deserializer.value.delegate.class: org.springframework.kafka.support.serializer.JsonDeserializer
      spring.json.use.type.headers: false
      spring.json.trusted.packages: io.lolance.contracts.events
  listener: { ack-mode: record, observation-enabled: true }
  template: { observation-enabled: true }
```

---

## 7. exchange-service и market-maker (Даник)

### 7.1 Ответственность exchange

Ядро биржи: игроки и API-ключи, инструменты, стакан и матчинг, балансы и позиции, резервирование, идемпотентность, лимиты, outbox → Kafka, восстановление после рестарта.

### 7.2 REST API

Все ручки (кроме `/admin`, `/internal`) требуют `X-API-Key`.

| Метод и путь | Описание | Успех | Ошибки |
|--------------|----------|-------|--------|
| `POST /api/orders` | поставить заявку. **Обязателен** `Idempotency-Key` (строка ≤ 64 символа) | `201` + `Order` | `400 VALIDATION`, `401 UNAUTHORIZED`, `404 UNKNOWN_TICKER`, `409 INSTRUMENT_DELISTED`, `422 INSUFFICIENT_FUNDS` / `INSUFFICIENT_SHARES` / `IDEMPOTENCY_KEY_REUSED`, `429 RATE_LIMITED` |
| `DELETE /api/orders/{orderId}` | отменить свою открытую заявку | `200` + `Order` (status=`CANCELLED`) | `404 ORDER_NOT_FOUND`, `409 ORDER_NOT_CANCELLABLE` (уже исполнена/отменена) |
| `GET /api/orders?status=OPEN&ticker=&page=&size=` | заявки игрока; `status`: `OPEN`, `FILLED`, `CANCELLED`, `ALL` | `200` страница `Order` | |
| `GET /api/orders/{orderId}` 🆕 | одна заявка | `200` | `404` |
| `GET /api/portfolio` | баланс и позиции игрока | `200` `Portfolio` | |
| `GET /api/orderbook/{ticker}?depth=10` | стакан (агрегировано по ценам) | `200` `OrderBook` | `404 UNKNOWN_TICKER` |
| `GET /api/instruments` 🆕 | список инструментов (для ботов и market-maker) | `200` `[Instrument]` | |
| `GET /api/instruments/{ticker}` 🆕 | один инструмент | `200` | `404` |
| `GET /api/trades?ticker=&mine=true&page=&size=` 🆕 | последние сделки | `200` | |
| `GET /api/me` 🆕 | идентификация по ключу (для bff и notification) | `200` `{playerId, displayName, kind}` | `401` |
| `POST /admin/players` 🆕 | завести игрока `{displayName, kind}` | `201` `{playerId, apiKey}` (ключ показывается **один раз**) | |
| `POST /admin/players/{playerId}/rotate-key` 🆕 | выпустить новый ключ, старый отозвать | `200` `{apiKey}` (показывается один раз) | `404` |
| `GET /internal/reconcile/portfolios` 🆕 | снимок балансов и позиций всех игроков (для сверки лидерборда) | `200` | |

**Заявка (запрос):**

```json
POST /api/orders
X-API-Key: k_live_abc
Idempotency-Key: 7c9e6679-7425-40de-944b-e07fc1f90ae7

{ "ticker": "STONKS", "side": "BUY", "type": "LIMIT", "quantity": 40, "priceMinor": 1250 }
```

Валидация: `quantity` 1…10 000; `priceMinor` ≥ 1 и **обязателен** для `LIMIT`, **запрещён** для `MARKET`.

**Order (ответ):** возвращается **после** матчинга (синхронно), поэтому клиент сразу видит результат.

```json
{
  "orderId": "0192f4a1-7a10-7c11-9d3e-1f0c2a9b7e03",
  "ticker": "STONKS", "side": "BUY", "type": "LIMIT",
  "quantity": 40, "priceMinor": 1250,
  "filledQuantity": 25, "avgFillPriceMinor": 1240,
  "status": "PARTIALLY_FILLED",
  "createdAt": "2026-12-09T10:15:30.100Z",
  "updatedAt": "2026-12-09T10:15:30.130Z"
}
```

`status`: `OPEN` · `PARTIALLY_FILLED` · `FILLED` · `CANCELLED` · `REJECTED`.

**Идемпотентность:**

| Ситуация | Ответ |
|----------|-------|
| Новый `Idempotency-Key` | `201`, заявка создана |
| Тот же ключ, то же тело | `200` + **та же** заявка + заголовок `Idempotent-Replayed: true` (ничего заново не исполняется) |
| Тот же ключ, **другое** тело | `422 IDEMPOTENCY_KEY_REUSED` |
| Нет заголовка | `400 VALIDATION` |

Хранение: таблица `idempotency_keys(player_id, key, request_hash, order_id, created_at)`, уникальный индекс `(player_id, key)`, TTL 24 ч. Запись ключа и создание заявки — в одной транзакции.

**Portfolio:**

```json
{
  "playerId": "…", "displayName": "bot-nikita",
  "balanceMinor": 987000,          // свободные деньги
  "reservedMinor": 13000,          // зарезервировано под открытые BUY
  "positions": [
    { "ticker": "STONKS", "quantity": 40, "reservedQuantity": 0, "avgPriceMinor": 1240 }
  ]
}
```

★ `?enrich=true` (опционально, Structured Concurrency): exchange параллельно запрашивает last price у market-data и данные мема у meme-service и добавляет `lastPriceMinor`, `title`, `imageUrl` в каждую позицию. Ошибка любого запроса отменяет остальные (`StructuredTaskScope`, preview). По умолчанию `enrich=false`; bff **не** использует эту ручку (он делает свой батч).

**OrderBook:**

```json
{
  "ticker": "STONKS",
  "lastPriceMinor": 1250,
  "bids": [ { "priceMinor": 1245, "quantity": 120 }, { "priceMinor": 1240, "quantity": 300 } ],
  "asks": [ { "priceMinor": 1255, "quantity": 80 },  { "priceMinor": 1260, "quantity": 200 } ],
  "asOf": "2026-12-09T10:15:30.140Z"
}
```

**Instrument:** `{ ticker, memeId, status: "TRADING"|"DELISTED", lastPriceMinor, listedAt, totalShares }`.

**Коды ошибок exchange:** `VALIDATION`, `UNAUTHORIZED`, `UNKNOWN_TICKER`, `INSTRUMENT_DELISTED`, `INSUFFICIENT_FUNDS`, `INSUFFICIENT_SHARES`, `IDEMPOTENCY_KEY_REUSED`, `ORDER_NOT_FOUND`, `ORDER_NOT_CANCELLABLE`, `RATE_LIMITED`, `SELF_TRADE` (см. 7.4).

### 7.3 Лимитер (Redis)

- 10 заявок/с на API-ключ, окно скользящее или token bucket (на выбор, фиксируется в ADR). Считаются `POST /api/orders` и `DELETE /api/orders/*`.
- Сверх лимита: `429`, заголовок `Retry-After: <секунды, целое ≥ 1>`, тело с `code: RATE_LIMITED`. Дополнительно возвращаем `X-RateLimit-Limit` и `X-RateLimit-Remaining`.
- Ключи `kind=MARKET_MAKER` 🆕 имеют повышенный лимит (по умолчанию 50 rps, настраивается `exchange.rate-limit.market-maker-rps`).
- **Redis недоступен:** выбор «пропускать всех» или «не пропускать никого» принимается **заранее** и записывается в ADR с обоснованием (сценарий хаос-дня). Рекомендация: пропускать (fail-open) с локальным запасным лимитером in-memory на ключ.

Лимитер стоит в цепочке Spring Security **после** аутентификации и считает по `playerId`, а не по сырому ключу: запросы без валидного ключа получают `401` и до лимитера и стакана не доходят (раздел 3a).

### 7.4 Матчинг и деньги

**Правила стакана:** приоритет «цена, затем время». Цена сделки = цена стоящей заявки. Лимитная заявка, не исполненная целиком, остаётся в стакане. Рыночная — исполняется по лучшим ценам, **остаток отменяется** (`CancelReason.MARKET_REMAINDER`); если встречных нет совсем — `REJECTED` и `0` сделок, без ошибки HTTP (`201`, status=`REJECTED`).

**Self-trade** 🆕: заявка игрока не исполняется против его же стоящей заявки (решение — отменить стоящую или пропустить — в ADR).

**Исполнитель:** стакан в памяти, **один поток-исполнитель на тикер**. Все операции с тикером (постановка, отмена, листинг/делистинг) сериализуются через очередь команд этого исполнителя:

```java
sealed interface OrderCommand permits PlaceLimit, PlaceMarket, Cancel {}
// исполнитель разбирает команду одним switch с паттернами, без default
```

Контекст игрока и API-ключа внутри исполнителя — `ScopedValue` (не `ThreadLocal`). Значение берётся из Spring Security (`PlayerPrincipal` в `SecurityContext`) и привязывается через `ScopedValue.where(...)` при передаче команды в исполнитель тикера (`SecurityContext` в другой поток сам не переходит).

**Резервирование:**

| Операция | Что резервируется |
|----------|------------------|
| BUY LIMIT | `quantity × priceMinor` минор. денег |
| SELL LIMIT / SELL MARKET | `quantity` акций (short-sell запрещён) |
| BUY MARKET | деньги под худшее исполнение по текущему стакану; излишек возвращается после матчинга (подробности — ADR) |

При исполнении по цене лучше лимита излишек резерва возвращается. Нельзя потратить больше, чем есть: проверка и резервирование — **атомарно** с постановкой заявки (проверка гонки «100 параллельных заявок на весь баланс → принята ровно одна»).

**Транзакция сделки:** сделка, изменение балансов/позиций обеих сторон, обновление заявок, **запись в outbox** — одна транзакция Postgres. Событие в Kafka уходит отдельным публикатором из outbox.

### 7.5 Схема БД (ориентир для Flyway)

```sql
players(id uuid pk, display_name text, kind text, created_at timestamptz)
api_keys(key_hash text pk, key_prefix text, player_id uuid fk, created_at timestamptz, revoked bool)   -- key_hash = SHA-256(ключ); сам ключ не хранится
accounts(player_id uuid pk, balance_minor bigint check (balance_minor >= 0), reserved_minor bigint check (reserved_minor >= 0))
instruments(ticker text pk, meme_id uuid unique, status text, last_price_minor bigint, total_shares bigint, listed_at timestamptz)
positions(player_id uuid, ticker text, quantity bigint check (quantity >= 0), reserved_quantity bigint check (reserved_quantity >= 0), avg_price_minor bigint, primary key (player_id, ticker))
orders(id uuid pk, player_id uuid, ticker text, side text, type text, quantity bigint, price_minor bigint,
       filled_quantity bigint, status text, seq bigint, created_at timestamptz, updated_at timestamptz)  -- seq = порядок «по времени» для восстановления стакана
trades(id uuid pk, ticker text, sequence bigint, price_minor bigint, quantity bigint, buyer_id uuid, seller_id uuid,
       buy_order_id uuid, sell_order_id uuid, kind text, executed_at timestamptz, unique (ticker, sequence))
idempotency_keys(player_id uuid, key text, request_hash text, order_id uuid, created_at timestamptz, primary key (player_id, key))
outbox(id uuid pk, topic text, key text, event_type text, payload jsonb, trace_context text, created_at timestamptz, published_at timestamptz null)
```

`CHECK (… >= 0)` на балансах — вторая линия обороны от двойной траты, но не замена атомарной логики.

**Outbox-публикатор:** отдельный поток читает строки `published_at IS NULL` порциями по порядку `created_at` (с `FOR UPDATE SKIP LOCKED`), публикует в Kafka, помечает `published_at`. Порядок внутри тикера сохраняется. При недоступности Kafka — копит, после подъёма доезжает всё без потерь и без пропусков по `sequence`. **`trace_context` сохраняется в строке** — иначе трейс оборвётся на exchange.

### 7.6 Системные игроки и бутстрап

| Сущность | Описание |
|----------|----------|
| `SYSTEM` 🆕 | служебный игрок-контрагент для делистинга (фиксированный UUID `00000000-0000-0000-0000-000000000001`); без лимитов баланса; не попадает в лидерборд |
| market-maker | при старте exchange создаёт игрока `kind=MARKET_MAKER` с ключом из env `BOOTSTRAP_MM_API_KEY` и балансом `1_000_000 HYP` (`100_000_000` minor), если его ещё нет |

### 7.7 Слушает Kafka

| Событие | Реакция |
|---------|---------|
| `MemeListed` | заводит инструмент (идемпотентно по `memeId`/`ticker`), зачисляет **10 000 акций** игроку market-maker. Игроки: стартовый баланс `1_000_000` minor (при регистрации) |
| `MemeDelisted` | исполнитель тикера: останавливает приём заявок (`409 INSTRUMENT_DELISTED`), отменяет все открытые заявки (`OrderCancelled`, reason=`DELISTED`, резервы освобождаются), для каждой позиции создаёт `TradeExecuted` с `kind=DELISTING_SETTLEMENT`, `sellerId=игрок`, `buyerId=SYSTEM`, по **последней цене**; инструмент → `DELISTED` |

Так лидерборд и баланс-сверка восстанавливаются только из потока `trades`.

### 7.8 Восстановление после рестарта

При старте: загрузить `instruments`; для каждого тикера прочитать `orders` со статусом `OPEN`/`PARTIALLY_FILLED` в порядке `seq` и пересобрать стакан; восстановить счётчик `sequence`; продолжить публикацию outbox. Критерий: после `docker restart exchange` посреди торгов балансы сходятся с суммой сделок.

### 7.9 Метрики exchange (дополнительно к стандартным)

| Метрика | Тип |
|---------|-----|
| `exchange_orders_total{type,side,result}` | counter |
| `exchange_match_duration_seconds{ticker}` | histogram (p99 → алерт) |
| `exchange_orderbook_depth{ticker,side}` | gauge |
| `exchange_outbox_pending` | gauge (рост = Kafka недоступна) |
| `exchange_outbox_publish_lag_seconds` | gauge |
| `exchange_rate_limited_total` | counter |
| `exchange_idempotent_replays_total` | counter |

### 7.10 market-maker

Служебный бот, отдельный процесс. Работает **только через публичное API** (как обычный игрок, с ключом `MM_API_KEY` = `BOOTSTRAP_MM_API_KEY`).

| Аспект | Контракт |
|--------|----------|
| Вход | `GET exchange /api/instruments` (список), `GET market-data /api/hype?tickers=...&window=1m` или SSE `/api/quotes/stream` (хайп и индикативная fair price) |
| Выход | `POST/DELETE exchange /api/orders` |
| Справедливая цена | `fair = base × clamp(1 + k × ln(1 + hype / h0) + momentumWeight × momentum)`, где `base` = цена листинга, `hype` — 1-минутный индекс хайпа, `momentum` — ограниченный по дедбенду и гейту `sign(log2(velocity)) × max(0, |log2(velocity)| − 0.75) × hype / (hype + h0/4)` (velocity ограничена `[0.1, 5]`). Параметры калибровки и клампы — в конфиге; **окончательная формула — ADR-0004** |
| Котирование | на каждый тикер — N уровней BUY ниже и SELL выше `fair` с шагом `spread`; размеры из конфига; на каждом цикле заявки переставляются (cancel/replace), только если `fair` сдвинулась больше порога |
| Лимиты | уважает `429`/`Retry-After` (бэкофф); использует повышенный лимит MM |
| Делистинг | тикер исчез из `/api/instruments` или `status=DELISTED` → прекращает котирование |
| Идемпотентность | каждая заявка с новым `Idempotency-Key`; повтор по таймауту — с тем же |
| Метрики | `mm_orders_placed_total`, `mm_fair_price{ticker}`, `mm_inventory{ticker}` |
| Конфиг (env) | `EXCHANGE_URL`, `MARKET_DATA_URL`, `MM_API_KEY`, `MM_REFRESH_MS`, `MM_SPREAD_MINOR`, `MM_LEVELS`, `MM_LEVEL_SIZE` |

Задержка листинга: market-maker может не успеть увидеть новый тикер сразу — опрос `/api/instruments` каждые `MM_REFRESH_MS`.

---

## 8. notification-service (Даник2)

### 8.1 Ответственность

Подписки игроков, проверка условий по потоку сделок и новостей, доставка в Telegram через RabbitMQ с ретраями, DLQ, дедупликацией, собственным ограничителем частоты и вечерним дайджестом.

### 8.2 REST API

Аутентификация игрока: `X-API-Key` → сервис вызывает `exchange GET /api/me`, результат кэшируется (Caffeine, TTL 5 мин) 🆕.

| Метод и путь | Описание |
|--------------|----------|
| `POST /api/telegram/link` 🆕 | выдаёт одноразовый код привязки `{code, expiresAt, botUsername}`; игрок отправляет боту `/start <code>` |
| `GET /api/telegram/status` 🆕 | `{linked: bool, chatIdMasked}` |
| `DELETE /api/telegram/link` 🆕 | отвязать |
| `POST /api/subscriptions` | создать подписку |
| `GET /api/subscriptions` | список подписок игрока |
| `DELETE /api/subscriptions/{id}` | удалить |
| `GET /admin/dlq` 🆕 | просмотр DLQ (счётчик и первые N сообщений) |
| `POST /admin/dlq/replay` 🆕 | вернуть сообщения из DLQ в основную очередь |
| `POST /admin/digest/run` 🆕 | запустить дайджест вручную (для демо) |

**Подписки:**

```json
POST /api/subscriptions
{ "type": "PRICE_ABOVE", "ticker": "FINE", "thresholdMinor": 15000, "oneShot": true }
```

| `type` | Поля | Срабатывает |
|--------|------|-------------|
| `PRICE_ABOVE` | `ticker`, `thresholdMinor` | цена последней сделки ≥ порога (по восходящему пересечению) |
| `PRICE_BELOW` | `ticker`, `thresholdMinor` | цена ≤ порога |
| `MY_TRADES` | — (опц. `ticker`) | каждая сделка, где игрок — покупатель или продавец |
| `NEWS` | `ticker` | новость `NewsPublished` по тикеру |
| `DAILY_DIGEST` | — | вечером: итоги дня (кол-во сделок, оборот, изменение портфеля по сделкам, топ-мувер) |

`oneShot=true` — после срабатывания подписка деактивируется. Для ценовых порогов срабатывание — по **пересечению**, а не при каждой сделке выше порога (иначе спам).

### 8.3 Пайплайн

```
Kafka[trades|news] ─► consumer (вирт. потоки) ─► SubscriptionMatcher ─► SendNotification ─► RabbitMQ[notify.send]
                                                                                                 │
                                           ┌──────── ошибка ◄─ TelegramSender (rate limiter, dedup) ◄┘
                                           ▼
                        retry-очереди (TTL) ──DLX──► notify.send ... после 5 попыток ─► notify.dlq
```

**SendNotification (сообщение в RabbitMQ):**

```json
{
  "notificationId": "sha256(subscriptionId + ':' + tradeId)",   // детерминированный, для дедупликации
  "playerId": "…", "chatId": 123456789,
  "kind": "PRICE_ABOVE",
  "text": "$FINE дороже 150.00 HYP: сейчас 150.25",
  "createdAt": "…", "attempt": 0
}
```

Заголовки AMQP: `traceparent`, `x-attempt`.

### 8.4 Топология RabbitMQ

| Объект | Тип | Параметры |
|--------|-----|-----------|
| `notify.exchange` | direct | основной |
| `notify.send` | queue | → DLX `notify.retry.exchange` при `nack` без requeue |
| `notify.retry.5s` · `.15s` · `.45s` · `.2m` · `.5m` | queues | `x-message-ttl` = задержка, `x-dead-letter-exchange=notify.exchange`, `x-dead-letter-routing-key=send` |
| `notify.dlq` | queue | после 5-й неудачи |
| `notify.digest.delay` | queue | отложенные дайджесты (TTL + DLX в `notify.send`) |

Логика ретрая: при ошибке отправки консьюмер публикует копию в `notify.retry.<delay[attempt]>` с `x-attempt+1`; при `attempt == 5` — в `notify.dlq`. Задержки растущие: 5 с → 15 с → 45 с → 2 м → 5 м.

Отложенный дайджест: отдельная очередь, чтобы не блокировать головой очереди (head-of-line) другие сообщения с разным TTL.

### 8.5 Дедупликация и «Повторная доставка не шлёт дубль»

Таблица `sent_notifications(notification_id text primary key, sent_at timestamptz, telegram_message_id bigint)`.
Порядок в обработчике: проверить `notification_id` → отправить в Telegram → записать в таблицу. Чтобы не слать дубль при падении **между** отправкой и записью, сначала вставляется строка со статусом `SENDING` (`INSERT … ON CONFLICT DO NOTHING`); если вставка не удалась (уже есть `SENT`) — сообщение подтверждается без отправки. Сценарий хаос-дня «Сообщения в RabbitMQ дублируются» проверяется именно этим.

Входящие Kafka-дубли (`eventId`) тоже отсекаются: уникальный индекс `(subscription_id, trade_id)` в `notification_log`.

### 8.6 Telegram

- Бот создаётся через @BotFather; токен — env `TELEGRAM_BOT_TOKEN`; username — `TELEGRAM_BOT_USERNAME`.
- Приём команд — **long polling** `getUpdates` (не нужен публичный URL). Команды: `/start <code>` (привязка), `/stop` (отвязка), `/status`.
- Отправка — HTTP-клиент `sendMessage`. Обработка кодов: `429` → уважать `retry_after` из ответа (ретрай), `5xx`/таймаут → ретрай по схеме 8.4, `403` (бот заблокирован) → отвязать чат и **не** ретраить.
- **Свой ограничитель частоты:** не более ~1 сообщения/с на чат и ~25–30 сообщений/с глобально (Bucket4j, in-memory). Превышение → сообщение ждёт (не теряется).
- Доступность: Telegram недоступен → circuit breaker, сообщения копятся в retry/DLQ; сервис остаётся живым (в тестах — WireMock с `429`, `500`, таймаутами).
- В облегчённом треке вместо Telegram — лог (`NotificationSender` — интерфейс с двумя реализациями: `TelegramSender`, `LogSender`; переключение `notification.sender=telegram|log`). 🆕 Этот профиль нужен и для интеграционных тестов.

### 8.7 БД (Flyway + jOOQ)

```sql
telegram_links(player_id uuid pk, chat_id bigint unique, linked_at timestamptz)
link_codes(code text pk, player_id uuid, expires_at timestamptz)
subscriptions(id uuid pk, player_id uuid, type text, ticker text null, threshold_minor bigint null,
              one_shot bool, active bool, last_state text null, created_at timestamptz)
sent_notifications(notification_id text pk, status text, sent_at timestamptz, telegram_message_id bigint null)
notification_log(subscription_id uuid, trade_id uuid, created_at timestamptz, primary key (subscription_id, trade_id))
daily_stats(day date, player_id uuid, trades_count int, volume_minor bigint, primary key (day, player_id))
```

Служебное: `last_price:{ticker}` держится в памяти/таблице для проверки пересечения порога.

### 8.8 Метрики

`notification_sent_total{kind,result}`, `notification_retry_total`, `notification_dlq_size` (gauge по `rabbitmq` API или счётчику), `notification_telegram_latency_seconds` (histogram), `notification_rate_limited_total`, `notification_dedup_skipped_total`. Алерт: рост `dlq_size`.

---

## 9. meme-service и meme-source (Кирилл)

### 9.1 Ответственность meme-service

Каталог мемов (Mongo), поиск (Elasticsearch), опрос внешних API (MemeSource, HypeNews), приём реакций → `HypeEvent`, публикация `MemeListed` / `MemeDelisted` / `NewsPublished`.

### 9.2 REST API

| Метод и путь | Описание |
|--------------|----------|
| `GET /api/memes?status=LISTED&sort=listedAt,desc&page=&size=` 🆕 | лента (для bff) |
| `GET /api/memes/{idOrTicker}` | карточка мема (принимает `memeId` или `ticker`) |
| `GET /api/memes/batch?tickers=A,B,C` 🆕 | **батч для bff** (убирает N+1): до 100 тикеров, ответ — массив `Meme` в произвольном порядке; отсутствующие тикеры молча пропускаются |
| `GET /api/memes/search?q=&tags=&from=&to=&page=&size=` | полнотекстовый поиск (опечатки — `fuzziness=AUTO`), фильтр по тегам (`tags=a,b` = И) и дате листинга |
| `GET /api/memes/suggest?prefix=&limit=5` | автодополнение по названию (completion suggester или `search_as_you_type`) |
| `POST /api/memes/{idOrTicker}/reactions` | принять реакции → `HypeEvent` в Kafka |
| `GET /api/memes/{idOrTicker}/comments?page=&size=` 🆕 | комментарии |
| `GET /api/news?ticker=&page=&size=` 🆕 | последние новости (из HypeNews, хранятся в Mongo, коллекция `news`) — для ленты событий в UI |
| `POST /admin/sync/memes` · `POST /admin/sync/news` 🆕 | форсировать опрос внешних API (для демо/тестов) |
| `POST /admin/search/reindex` | пересобрать индекс из Mongo **одной командой** (zero-downtime: новый индекс `memes-vN` → alias) |
| `POST /admin/memes/{idOrTicker}/delist` 🆕 | ручной делистинг (`reason=MANUAL`) |

**Meme (ответ):**

```json
{
  "memeId": "0192f4a1-0000-7000-8000-0000000000e1",
  "ticker": "STONKS",
  "title": "Stonks Guy",
  "imageUrl": "/images/stonks.jpg",
  "template": "stonks-guy",
  "tags": ["finance", "classic"],
  "captions": ["STONKS", "NOT STONKS"],
  "status": "LISTED",
  "initialPriceMinor": 1000,
  "listedAt": "2026-12-09T10:00:00Z",
  "sourceId": "ms-001"
}
```

**Реакции (запрос):**

```json
POST /api/memes/STONKS/reactions
{ "type": "LIKE", "count": 25, "source": "crowd-simulator" }
```

`type` ∈ `VIEW|LIKE|REPOST`, `count` 1…100 000. Ответ `202 Accepted`. Для делистнутого мема — `409`. Неизвестный мем — `404`. 🆕 При `meme.reactions.require-token=true` (включается на турнире) ручка требует `X-Internal-Token` (crowd-simulator, graphql-bff), иначе `401`; в разработке токен не обязателен. Продюсер ключует `HypeEvent` по `ticker`. Ручка должна выдерживать **тысячи запросов в секунду** (crowd-simulator в режиме «вирусный» увеличивает поток в десятки раз): виртуальные потоки, без синхронной записи в Mongo в горячем пути (реакции в Mongo — агрегированно, раз в N секунд, опционально).

### 9.3 Mongo и Elasticsearch

**Коллекция `memes`:** документ = `Meme` + `comments[]` (`{id, author, text, createdAt}`) + `source` (`{sourceId, fetchedAt}`). Индексы: уникальный по `ticker`, уникальный по `source.sourceId`, по `listedAt`.

**Индекс `memes-v1`** (alias `memes`): `title` (text + `.suggest`), `tags` (keyword), `captions` (text), `ticker` (keyword), `listedAt` (date), `status` (keyword).

**Консистентность Mongo ↔ ES:** Mongo — источник истины. Индексация нового мема — после записи в Mongo (асинхронно, в пределах секунд; «новый мем находится поиском быстро»). Реиндекс — `POST /admin/search/reindex` пересобирает с нуля из Mongo (batch-чтение, bulk-запись).

### 9.4 Ticker

Генерируется из названия: латиница/цифры, верхний регистр, 3–8 символов (`Stonks Guy` → `STONKS`); при коллизии — суффикс (`STONKS2`). Уникален навсегда (делистнутый тикер не переиспользуется).

### 9.5 Опрос внешних API

| Параметр | Значение по умолчанию (конфиг) |
|----------|-------------------------------|
| Интервал опроса MemeSource | 10 с (`@Scheduled`) |
| Интервал опроса HypeNews | 5 с |
| Таймауты | connect 1 с, read 2 с (MemeSource), 3 с (HypeNews) |
| Ретраи | до 3 попыток, экспоненциальный backoff **с джиттером** |
| Circuit breaker | Resilience4j: открывается при ≥50% ошибок/медленных (>2 с) вызовов за окно 10 вызовов; half-open через 20 с |
| Деградация | при открытом CB сервис продолжает жить (каталог, поиск, реакции работают), новости пропускаются, метрика и алерт |

Состояние курсора (`after`) хранится в Mongo (`sync_state`), чтобы после рестарта не терять и не дублировать. Дедуп новых мемов — по `source.sourceId`, новостей — по `newsId`.

### 9.6 Публикация событий

| Триггер | Событие |
|---------|---------|
| Новый мем сохранён в Mongo | `MemeListed` (`initialPriceMinor` из `meme.listing.initial-price-minor`, по умолчанию 1000; `totalShares=10000`) |
| Новость от HypeNews | `NewsPublished` в `news` |
| Новость `BANNED` по известному мему | `MemeDelisted(reason=BANNED, newsId)` + мем в Mongo → `DELISTED` + удалить/пометить в ES |
| Ручной делистинг | `MemeDelisted(reason=MANUAL)` |

Публикация событий — **после коммита в Mongo**. Для надёжности «Mongo → Kafka» в MVP допустим подход «сохранить → отправить, при сбое ретрай из `sync_state`/флага `published`»; транзакционный outbox для meme-service — по желанию (★, ADR).

### 9.7 Метрики

`meme_synced_total{source}`, `meme_reactions_received_total{type}`, `meme_external_call_seconds{target}` (histogram), `meme_circuit_breaker_state{name}` (gauge 0/1/2), `meme_es_index_lag_seconds`, стандартные `resilience4j_*`.

### 9.8 meme-source (внешний мир, Кирилл)

Имитация внешнего источника мемов. Простой Spring Boot, in-memory.

| Метод и путь | Описание |
|--------------|----------|
| `GET /api/memes?after={cursor}&limit=20` | новые мемы после курсора |
| `GET /images/{name}` | статическая картинка (можно отдавать заглушки из ресурсов) |
| `POST /admin/emit?count=1` | сгенерировать мем(ы) прямо сейчас |
| `POST /admin/config` | `{ "latencyMs": 0, "errorRate": 0.0, "errorStatus": 500, "autoEmitSeconds": 30 }` |

```json
GET /api/memes?after=ms-010&limit=20
{
  "items": [
    {
      "externalId": "ms-011",
      "title": "Sad Cat Monday",
      "imageUrl": "/images/sadcat.jpg",
      "template": "sad-cat",
      "tags": ["cats", "monday"],
      "captions": ["Monday again"],
      "createdAt": "2026-12-09T10:05:00Z"
    }
  ],
  "nextCursor": "ms-011"
}
```

🆕 **`imageUrl` — путь вида `/images/<name>`** (не docker-адрес): браузер игрока не видит `meme-source:8091`. Путь пробрасывается без изменений через meme-service, bff и web-ui; в compose `/images/` проксирует nginx web-ui на meme-source. Боты, которым картинка нужна, берут `http://<хост стенда>:8000/images/<name>`. Допустим и абсолютный `http(s)://` URL внешнего источника.

Генерация: из пула шаблонов (≥ 30 заготовок с названиями, тегами), автоэмит каждые `autoEmitSeconds`. `after` — идемпотентный курсор (повторный запрос того же курсора возвращает те же элементы).

---

## 10. market-data-service (Ренат)

### 10.1 Ответственность

Потребляет `trades`, `hype`, `players`; пишет в ClickHouse пачками; считает свечи и индекс хайпа; рассылает котировки по SSE через Redis Pub/Sub; отдаёт аналитику ботам; ведёт лидерборд.

### 10.2 REST API

| Метод и путь | Описание |
|--------------|----------|
| `GET /api/quotes` 🆕 | снимок: последняя цена и изменение по всем тикерам |
| `GET /api/quotes/stream?tickers=A,B` | **SSE**-поток цен и хайпа (без `tickers` — все) |
| `GET /api/candles/{ticker}?interval=1m\|5m\|1h&from=&to=&limit=` | свечи OHLC; по умолчанию последние 100 |
| `GET /api/hype/{ticker}?window=15m` | хайп-индекс одного тикера |
| `GET /api/hype?tickers=A,B,C&window=1h` 🆕 | **батч для bff и market-maker** (включает `velocity`, `trend`, `totals`) |
| `GET /api/hype/{ticker}/series?window=1h&step=1m` 🆕 | временной ряд для графика хайпа: `{ticker, step, points:[{t, value}]}`, где `value` — взвешенная сумма реакций в корзине `step`; до 60 точек |
| `GET /api/analytics/top-movers?window=15m&by=price\|hype\|velocity&limit=10&offset=0` | топ растущих/падающих; `by=velocity` — самые «вирусные» (для радара и сортировки ленты), `offset` — для пагинации |
| `GET /api/leaderboard?limit=50` 🆕 | лидерборд портфелей |
| `POST /admin/leaderboard/reconcile` 🆕 | сверка с `exchange /internal/reconcile/portfolios`; возвращает расхождения |

Допустимые окна: `1m`, `5m`, `15m`, `1h`.

**Quote:** `{ "ticker": "STONKS", "lastPriceMinor": 1250, "change1mPct": 2.1, "change15mPct": 5.4, "volume15m": 840, "asOf": "…" }`

**Candle:** `{ "ticker": "STONKS", "interval": "1m", "openTime": "…", "open": 1240, "high": 1260, "low": 1235, "close": 1250, "volume": 310, "trades": 14 }` (цены — minor).

**Hype:**

```json
{
  "ticker": "STONKS", "window": "15m",
  "index": 412.5, "eventsCount": 1830, "ratePerMin": 122.0,
  "velocity": 6.3,                       // скорость роста: ratePerMin за последнюю минуту / средний ratePerMin за 15 мин
  "trend": "VIRAL",                      // VIRAL | RISING | FLAT | FADING
  "totals": { "views": 154200, "likes": 9830, "reposts": 1240 },   // накопленные реакции с момента листинга
  "computedAt": "…"
}
```

Батч возвращает `{ "items": [ {…}, {…} ] }`; для тикера без данных — `index: 0`.

**Top movers:** `{ "window": "15m", "items": [ { "ticker": "…", "changePct": 12.5, "lastPriceMinor": 1400, "hypeIndex": 530.1, "velocity": 6.3, "trend": "VIRAL" } ] }`.

**Leaderboard:**

```json
{
  "asOf": "2026-12-09T10:20:00Z",
  "entries": [
    { "rank": 1, "playerId": "…", "displayName": "bot-kirill",
      "portfolioValueMinor": 1103400, "cashMinor": 920000, "positionsValueMinor": 183400 }
  ]
}
```

### 10.3 SSE

`GET /api/quotes/stream` → `Content-Type: text/event-stream`.

```
event: price
data: {"ticker":"STONKS","priceMinor":1250,"change1mPct":2.1,"ts":"2026-12-09T10:15:30.140Z"}

event: hype
data: {"ticker":"STONKS","index15m":412.5,"velocity":6.3,"trend":"VIRAL","totals":{"views":154200,"likes":9830,"reposts":1240},"ts":"2026-12-09T10:15:31Z"}

: heartbeat
```

Heartbeat — комментарий каждые 15 с. `price` — на каждую сделку (можно с троттлингом ≤ 5/с на тикер), `hype` — раз в секунду на изменившиеся тикеры.

**Архитектура рассылки:** consumer → Redis `PUBLISH quotes:{ticker}` → каждый инстанс подписан (реактивный Redis) и раздаёт локальным клиентам через `Sinks.Many` с **ограниченным буфером** и политикой `onBackpressureLatest`/drop-oldest. Медленный клиент (читает раз в 10 с) получает последние значения, **память не растёт** (проверка — метрика размера буферов/heap и `market_data_sse_dropped_total`); клиент, не читающий дольше N секунд, отключается. Метрика `market_data_sse_open`.

### 10.4 Приём данных в ClickHouse

- Kafka batch-listener (`max.poll.records` ~ 500–2000) → вставка пачками **по размеру (≥ 1000 строк) или времени (≥ 1 с)**, что наступит раньше. Построчные вставки запрещены (проверяется тестом и метрикой `clickhouse_insert_rows` / `clickhouse_insert_batches`).
- Дедупликация: `trades_raw` на `ReplacingMergeTree` с ключом `(ticker, trade_id)` + чтение через `FINAL`/агрегирование; плюс дедуп по `eventId` в памяти (LRU) на горячем пути. Повторная доставка сделки не должна давать вторую свечную сделку.
- Порядок: сделки одного тикера идут в одной партиции (ключ = тикер); проверка монотонности `sequence` (метрика `market_data_out_of_order_total`).

**Ориентир DDL:**

```sql
CREATE TABLE trades_raw (
  trade_id UUID, ticker LowCardinality(String), sequence UInt64,
  price Int64, quantity Int64, buyer_id UUID, seller_id UUID,
  kind LowCardinality(String), executed_at DateTime64(3, 'UTC')
) ENGINE = ReplacingMergeTree
  PARTITION BY toYYYYMMDD(executed_at)
  ORDER BY (ticker, trade_id);

CREATE TABLE hype_raw (
  event_id UUID, ticker LowCardinality(String),
  reaction_type LowCardinality(String), count UInt64, occurred_at DateTime64(3, 'UTC')
) ENGINE = ReplacingMergeTree ORDER BY (ticker, event_id) PARTITION BY toYYYYMMDD(occurred_at);

-- Свечи: материализованные представления в AggregatingMergeTree, по одному на интервал (1m, 5m, 1h)
CREATE TABLE candles_1m (
  ticker LowCardinality(String), open_time DateTime('UTC'),
  open AggregateFunction(argMin, Int64, DateTime64(3)),
  high SimpleAggregateFunction(max, Int64),
  low  SimpleAggregateFunction(min, Int64),
  close AggregateFunction(argMax, Int64, DateTime64(3)),
  volume SimpleAggregateFunction(sum, Int64),
  trades SimpleAggregateFunction(sum, UInt64)
) ENGINE = AggregatingMergeTree ORDER BY (ticker, open_time);
CREATE MATERIALIZED VIEW candles_1m_mv TO candles_1m AS
SELECT ticker, toStartOfMinute(executed_at) AS open_time,
       argMinState(price, executed_at) AS open, max(price) AS high, min(price) AS low,
       argMaxState(price, executed_at) AS close, sum(quantity) AS volume, count() AS trades
FROM trades_raw WHERE kind = 'MATCH' GROUP BY ticker, open_time;
```

Сделки `DELISTING_SETTLEMENT` в свечи **не** попадают (по умолчанию) и не двигают цену.

### 10.5 Индекс хайпа

Формула — ADR Рената. Контракт для потребителей: `index ≥ 0`, растёт при росте потока реакций, убывает с затуханием; окна 1m/5m/15m/1h.
Рекомендованный старт 🆕:

```
bucket(t)  = Σ_{минута t} (VIEW·1 + LIKE·5 + REPOST·20) · count
index(w)   = Σ_{последние w минут} bucket(t) · decay(age)       // decay — линейный или экспоненциальный
```

Окна на потоке минутных бакетов реализуются `Gatherers.windowSliding(n)`. Горячее значение держится в памяти + кэш `hype:{ticker}:{window}` (Redis, TTL 5 с); холодное восстанавливается из `hype_raw` при рестарте.

**Тренд и скорость** 🆕 (пороги — в конфиге и ADR Рената):

```
velocity = rate_1m / max(rate_15m_avg, ε)           // rate — взвешенные реакции в минуту
trend    = VIRAL   если velocity ≥ 5  и rate_1m ≥ minRate
           RISING  если velocity ≥ 1.5
           FADING  если velocity ≤ 0.5
           FLAT    иначе
```

`totals` (накопленные просмотры/лайки/репосты) ведутся в Redis-хэше по тикеру и восстанавливаются из `hype_raw` при рестарте. Ряд `series` собирается из тех же минутных бакетов, что и индекс хайпа.

### 10.6 Лидерборд

- **Стоимость портфеля** = `cash + Σ(quantity × lastPrice)`, где `lastPrice` — цена последней сделки тикера (`kind=MATCH`); для тикера без сделок — цена листинга; делистнутые позиции уже закрыты (`DELISTING_SETTLEMENT`).
- Состояние игрока восстанавливается **только из потока сделок и `players`**: `cash0 = initialBalanceMinor` (из `PlayerRegistered`), далее `cash -= qty·price` для покупателя, `+= ` для продавца; позиции аналогично. `SYSTEM` и игроки `kind=MARKET_MAKER` в лидерборд не попадают.
- Хранение: Redis sorted set `lb:portfolio` (score = стоимость в minor), обновление — при сделках с участием игрока и при изменении цены тикера (по индексу «тикер → держатели» либо пересчётом раз в секунду).
- Сверка: `POST /admin/leaderboard/reconcile` сравнивает со снимком exchange `GET /internal/reconcile/portfolios`; любое расхождение — баг команды (метрика `market_data_reconcile_diff_players`, алерт).

### 10.7 Метрики

`market_data_events_consumed_total{topic}`, `market_data_consumer_lag{topic}` (или стандартная из Kafka), `market_data_clickhouse_batch_size`, `market_data_clickhouse_insert_seconds`, `market_data_sse_open`, `market_data_sse_dropped_total`, `market_data_out_of_order_total`, `market_data_dedup_skipped_total`.

---

## 11. crowd-simulator и hype-news (Ренат)

### 11.1 crowd-simulator

Имитирует толпу: смотрит, лайкает, репостит.

| Аспект | Контракт |
|--------|----------|
| Список мемов | consumer топика `memes` (group `crowd-simulator`): добавляет тикер при `MemeListed`, удаляет при `MemeDelisted` (+ стартовое чтение с earliest) |
| Выход | `POST meme-service /api/memes/{ticker}/reactions` (пачки `count`) |
| Базовый поток | для каждого мема случайная «базовая популярность»; VIEW:LIKE:REPOST ≈ 100:10:1; тик раз в `CROWD_TICK_MS` (по умолчанию 500 мс), пачками |
| Вирусность | в среднем раз в несколько минут случайный мем «вирусится»: поток × 20–50 на `durationSec`, затем плавное затухание |
| Админка | `POST /admin/viral/{ticker}?multiplier=30&durationSec=60` → `202` (`404` для неизвестного/делистнутого тикера) · `POST /admin/config` `{ "baseRate": 1.0, "viralProbabilityPerMin": 0.1 }` · `GET /admin/state` — текущие множители по тикерам |
| Устойчивость | недоступность meme-service → ретраи с джиттером, не падать, копить ограниченный буфер/дропать |
| Метрики | `crowd_reactions_sent_total{type}`, `crowd_active_viral` |

Генерация нагрузки — на виртуальных потоках; общий поток может достигать нескольких сотен RPS на тикер в вирусном режиме.

### 11.2 hype-news (внешний мир)

Имитация медленного и нестабильного API новостей.

| Метод и путь | Описание |
|--------------|----------|
| `GET /api/news?after={cursor}&limit=20` | новости после курсора |
| `POST /admin/config` | `{ "latencyMs": 0, "latencyJitterMs": 0, "errorRate": 0.0, "errorStatus": 500 }` (`latencyMs: 5000` = сценарий хаос-дня «HypeNews отвечает за 5 секунд») |
| `POST /admin/news` | вручную вбросить новость `{ "externalMemeId": "ms-011", "type": "BANNED", "headline": "…" }` |
| `POST /admin/auto?enabled=true&everySeconds=45` | авто-генерация новостей |

```json
GET /api/news?after=n-041&limit=20
{
  "items": [
    {
      "newsId": "0192f4a2-0000-7000-8000-000000000f01",
      "externalMemeId": "ms-011",
      "type": "BANNED",
      "headline": "Sad Cat Monday забанили",
      "publishedAt": "2026-12-09T10:07:00Z"
    }
  ],
  "nextCursor": "n-042"
}
```

`type` ∈ `BANNED | TRENDING | MENTIONED`. В авто-режиме выбирает `externalMemeId` из `GET meme-source /api/memes` (кэшированный список) или из ручного списка; доля `BANNED` настраивается (по умолчанию ≈ 10%). Задержки и ошибки применяются **к части запросов** (`errorRate`), чтобы клиент встретил смешанный режим.

meme-service сопоставляет `externalMemeId` → `memeId` по `source.sourceId`; новость на неизвестный мем сохраняется/публикуется без `memeId`/`ticker`.

---

## 12. graphql-bff (Никита)

### 12.1 Ответственность

Единая GraphQL-схема для «экранов» (в том числе для [web-ui](#12a-web-ui--фронтенд-даник-и-кирилл)): портфель, карточка мема, лента, поиск, лидерборд, стакан, уведомления. Данные берёт по HTTP из exchange, meme-service, market-data и notification через `@HttpExchange`-клиенты. Решает N+1, частичные ответы, пробрасывает `X-API-Key` и trace-context.

### 12.2 Схема (черновик, каноническая — `contracts/graphql/schema.graphqls`)

```graphql
type Query {
  me: Me!
  meme(ticker: String!): Meme
  memes(sort: FeedSort = NEW, first: Int = 20, after: String): MemeConnection!   # лента и список рынка
  search(q: String!, tags: [String!], from: DateTime, to: DateTime, first: Int = 20): [Meme!]!
  suggest(prefix: String!, limit: Int = 5): [String!]!
  orderBook(ticker: String!, depth: Int = 10): OrderBook
  candles(ticker: String!, interval: CandleInterval!, limit: Int = 100): [Candle!]!
  topMovers(window: HypeWindow = M15, by: MoverKind = PRICE, limit: Int = 10): [Mover!]!
  leaderboard(limit: Int = 50): [LeaderboardEntry!]!
  recentTrades(ticker: String!, limit: Int = 50): [Trade!]!
  notifications: NotificationSettings!            # статус Telegram + подписки игрока
  hypeSeries(ticker: String!, window: HypeWindow = H1): [HypePoint!]!
  news(ticker: String, first: Int = 20): [NewsItem!]!
}

type Mutation {                                   # 🆕 обязательны (нужны web-ui)
  placeOrder(input: PlaceOrderInput!, idempotencyKey: String!): Order!
  cancelOrder(orderId: ID!): Order!
  createSubscription(input: CreateSubscriptionInput!): SubscriptionRule!
  deleteSubscription(id: ID!): Boolean!
  createTelegramLink: TelegramLink!
  unlinkTelegram: Boolean!
  react(input: ReactInput!): Boolean!             # лайк/репост/пачка просмотров из ленты
}

type Subscription {                               # 🆕 нужна web-ui для живых цен, поверх SSE market-data
  quotes(tickers: [String!]): Quote!              # без аргумента — все тикеры
  hypeUpdates(tickers: [String!]): HypeTick!      # живые счётчики и тренд для ленты и радара
}

input PlaceOrderInput { ticker: String!  side: Side!  type: OrderType!  quantity: Int!  priceMinor: Long }
input CreateSubscriptionInput { type: NotificationType!  ticker: String  thresholdMinor: Long  oneShot: Boolean = false }
type Trade { ticker: String!  price: Money!  quantity: Int!  executedAt: DateTime!  aggressorSide: Side! }
type TelegramLink { code: String!  expiresAt: DateTime!  botUsername: String! }
type NotificationSettings { telegramLinked: Boolean!  subscriptions: [SubscriptionRule!]! }
type SubscriptionRule { id: ID!  type: NotificationType!  ticker: String  threshold: Money  oneShot: Boolean!  active: Boolean! }
enum NotificationType { PRICE_ABOVE PRICE_BELOW MY_TRADES NEWS DAILY_DIGEST }

type Me {
  playerId: ID!
  displayName: String!
  balance: Money!
  reserved: Money!
  positions: [Position!]!
  openOrders: [Order!]!
}

type Position {
  quantity: Int!
  reservedQuantity: Int!
  avgPrice: Money!
  meme: Meme                  # null + error в errors, если meme-service недоступен
}

type Meme {
  ticker: String!
  title: String!
  imageUrl: String!
  tags: [String!]!
  status: MemeStatus!
  listedAt: DateTime!
  lastPrice: Money            # market-data /api/quotes (батч)
  hype: Hype                  # market-data /api/hype (батч)
  stats: MemeStats            # накопленные реакции (берётся из market-data, тот же батч-вызов)
}

type Hype { index5m: Float  index15m: Float  index1h: Float  velocity: Float  trend: Trend }
type MemeStats { views: Long!  likes: Long!  reposts: Long! }
type HypePoint { t: DateTime!  value: Float! }
type HypeTick { ticker: String!  index15m: Float!  velocity: Float!  trend: Trend!  stats: MemeStats!  ts: DateTime! }
type NewsItem { newsId: ID!  ticker: String  type: NewsType!  headline: String!  publishedAt: DateTime! }
input ReactInput { ticker: String!  type: ReactionType!  count: Int = 1 }
type Money { minor: Long!  hyp: Float! }          # hyp = minor / 100.0
type OrderBook { ticker: String!  lastPrice: Money  bids: [Level!]!  asks: [Level!]! }
type Level { price: Money!  quantity: Int! }
type Order { id: ID!  ticker: String!  side: Side!  type: OrderType!  quantity: Int!  price: Money
             filledQuantity: Int!  status: OrderStatus! }
type Candle { openTime: DateTime!  open: Money!  high: Money!  low: Money!  close: Money!  volume: Int! }
type Quote { ticker: String!  price: Money!  change1mPct: Float  ts: DateTime! }
type Mover { ticker: String!  changePct: Float!  meme: Meme }
type LeaderboardEntry { rank: Int!  displayName: String!  portfolioValue: Money! }

enum Side { BUY SELL }   enum OrderType { LIMIT MARKET }   enum MemeStatus { LISTED DELISTED }
enum OrderStatus { OPEN PARTIALLY_FILLED FILLED CANCELLED REJECTED }
enum CandleInterval { M1 M5 H1 }   enum HypeWindow { M1 M5 M15 H1 }   enum MoverKind { PRICE HYPE }
enum FeedSort { NEW HOT VIRAL }   enum Trend { VIRAL RISING FLAT FADING }   enum ReactionType { VIEW LIKE REPOST }   enum NewsType { BANNED TRENDING MENTIONED }
scalar DateTime  scalar Long
```

Пример (из ТЗ) — должен работать и укладываться в **3 HTTP-вызова** независимо от числа позиций:

```graphql
query {
  me {
    balance { minor }
    positions { quantity avgPrice { minor } meme { ticker title imageUrl hype { index1h } } }
  }
}
```

Вызовы: (1) `exchange GET /api/portfolio` → (2) `meme-service GET /api/memes/batch?tickers=…` → (3) `market-data GET /api/hype?tickers=…&window=1h`. 2 и 3 — параллельно.

### 12.3 N+1 и батчи

- Поля `Position.meme`, `Meme.lastPrice`, `Meme.hype`, `Mover.meme` — через `@BatchMapping` (или `DataLoader` + `BatchLoaderRegistry`). Портфель из 20 позиций = 3 вызова, а не 21; проверка — в трейсе (3 клиентских span-а) и тесте на WireMock со счётчиком вызовов.
- Список тикеров для батча — уникальный, ≤ 100 (при превышении — чанки).

### 12.3a Сортировки ленты и реакции 🆕

| `sort` | Реализация в bff |
|--------|------------------|
| `NEW` | `meme-service GET /api/memes?status=LISTED&sort=listedAt,desc` (курсор meme-service) |
| `HOT` | `market-data GET /api/analytics/top-movers?by=hype&window=15m&limit=N&offset=M` → `meme-service GET /api/memes/batch?tickers=…` |
| `VIRAL` | то же с `by=velocity`, в выдачу попадают только `trend ∈ {VIRAL, RISING}` |

Курсор для `HOT`/`VIRAL` — непрозрачная строка (base64 от `offset`); ранжирование кэшируется на ~30 с, чтобы страницы не «ехали» при скролле. Мутация `react` вызывает `meme-service POST /api/memes/{ticker}/reactions` с `X-Internal-Token`, `source=web-ui` и ограничивает `count` (для `LIKE`/`REPOST` ≤ 1, для `VIEW` ≤ 20), частота — не более 5 вызовов/с на ключ. Подписка `hypeUpdates` строится на SSE-событиях `hype` market-data, отфильтрованных по запрошенным тикерам.

### 12.4 Частичные ответы

Упал один источник (например, market-data) → поле, которое от него зависит, = `null`, в `errors` добавляется запись:

```json
{
  "data": { "me": { "positions": [ { "quantity": 40, "meme": { "ticker": "STONKS", "hype": null } } ] } },
  "errors": [
    { "message": "market-data unavailable", "path": ["me","positions",0,"meme","hype"],
      "extensions": { "code": "SOURCE_UNAVAILABLE", "source": "market-data" } }
  ]
}
```

HTTP-статус при частичном ответе — `200`. `500` допустим только при неперехваченной ошибке самого bff. Для этого поля, зависящие от внешнего источника, объявляются **nullable**, а клиенты имеют таймаут (по умолчанию 2 с) и circuit breaker.

### 12.5 Аутентификация и транспорт

- `X-API-Key` из входящего запроса пробрасывается в exchange (`HttpGraphQlInterceptor` + `ClientHttpRequestInterceptor`). В `me` — вызов `exchange /api/me` (кэш по ключу). Ключ не логируется. Аутентификация и права на резолверах — Spring Security (`@PreAuthorize`, аноним видит только публичные поля), см. [раздел 3a](#3a-безопасность-spring-security).
- `traceparent` продолжается во все исходящие вызовы (автоматически через Micrometer Tracing).
- GraphiQL — `/graphiql`, endpoint — `/graphql`, WebSocket для subscription — `/graphql` (протокол `graphql-ws`; нужен web-ui).

### 12.6 Подписка `quotes(tickers)` (нужна web-ui)

`Flux<Quote>` поверх `WebClient` → `market-data GET /api/quotes/stream?tickers=…`; события `price` мапятся в `Quote`. Отписка клиента отменяет SSE-соединение. Ошибки downstream-сервисов маппятся в `errors[].extensions.code` (в т.ч. `retryAfterSeconds` для `RATE_LIMITED`) — см. [12a.6](#12a-web-ui--фронтенд-даник-и-кирилл).

### 12.7 Метрики и тесты

`bff_downstream_calls_total{target,result}`, `bff_downstream_seconds{target}`, `bff_partial_responses_total`. Тесты — `GraphQlTester` + WireMock (в том числе таймаут/500 каждого источника → частичный ответ).

---

## 12a. web-ui — фронтенд (Даник и Кирилл) 🆕

> В исходном ТЗ фронтенд не обязателен («экраны — это GraphiQL, Swagger UI и Grafana»). Команда решила делать полноценный UI, поэтому он вводится как **десятый сервис** — одно веб-приложение с двумя зонами владения: **«Биржа»** (Даник) и **«Лента и вирусность»** (Кирилл). GraphiQL, Swagger UI и Grafana остаются инструментами разработчиков и ведущего.

### 12a.1 Место в архитектуре

```
Браузер ──HTTP──► web-ui (nginx: статика SPA) ──┬── /graphql (HTTP + WebSocket) ──► graphql-bff ──► exchange · market-data · meme-service · notification
                                                └── /images/*                 ──► meme-source (картинки мемов)
```

- Единственная точка входа данных для UI — **graphql-bff**. UI не знает про exchange, market-data, meme-service и Kafka.
- nginx в контейнере web-ui — **reverse proxy**: `/graphql` → `graphql-bff:8080` (включая `Upgrade: websocket` для подписок), `/images/` → `meme-source:8091/images/`. Браузер видит один origin, CORS не нужен, внутренние docker-имена наружу не утекают.
- Образ `web-ui` (multi-stage: `node` собирает → `nginx` раздаёт). Порт на хосте — `8000`. В разработке — `npm run dev` (Vite, `5173`) с proxy на `localhost:8080` и `localhost:8091`.

### 12a.2 Стек (рекомендация, финал — ADR Даника)

| Слой | Выбор | Почему |
|------|-------|--------|
| Фреймворк | React 18 + TypeScript + Vite | стандарт, быстрая сборка |
| GraphQL-клиент | urql или Apollo Client + `graphql-ws` | поддержка subscriptions |
| Типы | `graphql-codegen` из `contracts/graphql/schema.graphqls` | контракт-first: схема изменилась → сборка UI падает |
| Графики | `lightweight-charts` (свечи), лёгкие SVG sparkline (хайп) | свечи OHLC «из коробки» |
| Лента | `react-virtuoso` или `react-window` + `IntersectionObserver` | бесконечный скролл без тормозов |
| Стили | Tailwind CSS | быстро, без дизайнера |
| Тесты | Vitest + Testing Library; ★ Playwright e2e-смоук | см. 12a.9 |

Облегчённый вариант из ТЗ (Thymeleaf + htmx) возможен только для «Биржи»; для ленты с живыми счётчиками рекомендуется SPA.

### 12a.3 Разделение: одно приложение, две зоны владения

| Зона | Владелец | Каталог | Что делает |
|------|----------|---------|-----------|
| **Каркас (shell)** | Даник | `src/app`, `src/shared` | Vite+TS проект, роутинг, навигация и layout, GraphQL-клиент (HTTP + WS), codegen, экран входа и хранение ключа, форматирование денег, глобальная обработка ошибок (`RATE_LIMITED`, `SOURCE_UNAVAILABLE`), `nginx.conf`, `Dockerfile`, CI-job |
| **Биржа** | Даник | `src/features/exchange` | рынок, торговая панель, стакан, свечи, портфель и заявки, лидерборд/турнир, уведомления (12a.4) |
| **Лента и вирусность** | Кирилл | `src/features/feed` | лента-скролл, радар вирусности, мемная часть карточки, поиск, ★ панель ведущего (12a.5) |

**Правила совместной работы:**

1. **Каркас — первым.** Даник выкладывает рабочий каркас (вход, роутинг, GraphQL-клиент, codegen) в первые 1–2 дня. До этого Кирилл работает в песочнице `features/feed/sandbox` на моках и переносит код, когда каркас готов.
2. **Границы модулей.** Импорты между зонами — только через `features/<zone>/public.ts` (правило ESLint `no-restricted-imports`). Внутренности чужой зоны не трогаем.
3. **Публичные виджеты** — принимают только `ticker`, сами тянут данные через GraphQL:
   - Даник: `<PriceBadge ticker/>` (цена и изменение, live), `<TradeWidget ticker/>` (форма заявки), `<OrderBookWidget ticker/>`, `<CandlesWidget ticker/>`.
   - Кирилл: `<MemeContent ticker/>` (картинка, подписи, теги, комментарии), `<HypeBadge ticker/>` (индекс, тренд), `<HypeSparkline ticker/>`.
4. **Страница `/meme/:ticker`** собирается из виджетов обеих зон; её раскладкой владеет Кирилл (контент слева, торговая колонка Даника справа). Лента Кирилла показывает цену через `PriceBadge` и открывает `TradeWidget` в модальном окне по кнопке «Купить».
5. **GraphQL-документы** каждая зона держит в своём каталоге; общие фрагменты — `src/shared/fragments`, изменения только PR с ревью обеих сторон.
6. **Моки:** каждая зона ведёт свои заглушки в `contracts/stubs/graphql/<zone>/`.
7. **Ревью:** UI-PR одного ревьюит другой (плюс правило ТЗ — ревьюит не владелец).

### 12a.4 Зона «Биржа» (Даник)

| # | Экран / маршрут | Что показывает | Источник (через bff) |
|---|-----------------|----------------|---------------------|
| 1 | **Вход** (shell) | поле «API-ключ», проверка запросом `me`, «Выйти» | `me` |
| 2 | **Рынок** `/market` | таблица листингов: картинка, тикер, название, цена, изменение 1 мин/15 мин, хайп, sparkline цены; сортировка; блок «топ-мувер»; цены обновляются live | `memes`, `topMovers`, подписка `quotes` |
| 3 | **Торговая колонка** (виджеты в `/meme/:ticker`) | свечи 1m/5m/1h, стакан (глубина 10), последние сделки, **форма заявки** | `candles`, `orderBook`, `recentTrades`, `placeOrder` |
| 4 | **Портфель** `/portfolio` | баланс, зарезервировано, позиции (кол-во, средняя цена, текущая, P&L), открытые заявки с «Отменить» | `me { balance positions openOrders }`, `cancelOrder` |
| 5 | **Лидерборд / Турнир** `/leaderboard` | живая таблица портфелей (обновление 2–5 с), подсветка «я», график топ-5 (опц.) | `leaderboard` |
| 6 | **Уведомления** `/notifications` 🆕 | статус Telegram и привязка (код и ссылка на бота), список подписок, создание/удаление (`PRICE_ABOVE/BELOW`, `MY_TRADES`, `NEWS`, `DAILY_DIGEST`) | `notifications`, мутации подписок |

**Форма заявки:** BUY/SELL и LIMIT/MARKET, поля `quantity` и `price` (в HYP; UI конвертирует в minor ×100), подсказка «максимум можно купить N», подтверждение. На каждый клик — **новый** `Idempotency-Key` (`crypto.randomUUID()`); при сетевом таймауте и повторе — **тот же** ключ.

### 12a.5 Зона «Лента и вирусность» (Кирилл)

| # | Экран / маршрут | Что показывает | Источник (через bff) |
|---|-----------------|----------------|---------------------|
| 1 | **Лента** `/feed` (главная, `/` редиректит сюда) | бесконечный скролл карточек мемов, как в соцсети: картинка, название, теги, подписи, счётчики 👁 ❤ 🔁 (live), бейдж тренда (🔥 VIRAL / RISING / FADING), цена с изменением (`PriceBadge`), кнопки «Лайк», «Репост», «Купить» | `memes(sort)`, подписка `hypeUpdates`, `react` |
| 2 | **Радар вирусности** `/viral` | «как мемы вирусятся в сети»: топ мемов по скорости роста хайпа, у каждого живой график хайпа за час (шаг 1 мин) и бейдж тренда; лента событий (новости `BANNED/TRENDING/MENTIONED`, новые листинги, делистинги); ★ «пузырьковая карта» (размер = индекс хайпа, цвет = тренд, анимация при скачке) | `memes(sort: VIRAL)`, `hypeSeries`, `news`, подписка `hypeUpdates` |
| 3 | **Карточка мема** `/meme/:ticker` (контентная часть) | `MemeContent`, график хайпа (`HypeSparkline` крупно), статистика реакций, новости по мему + торговая колонка Даника | `meme`, `hypeSeries`, `news` |
| 4 | **Поиск** `/search` | строка с автодополнением (`suggest`), фильтры по тегам и дате, результаты с ценой и бейджем тренда | `search`, `suggest` |
| 5 | ★ **Панель ведущего** `/host` | кнопки «сделать вирусным», «забанить мем», «эмитировать мем», слайдеры задержки HypeNews — для шоу и хаос-дня (12a.8) | admin-вызовы через nginx |

**Сортировки ленты** (`FeedSort`): `NEW` — по времени листинга; `HOT` — по индексу хайпа за 15 мин; `VIRAL` — мемы с трендом `VIRAL`/`RISING`, по убыванию скорости. Переключатель вкладками.

**Реакции из ленты (UI → хайп → цена):**

- `VIEW` — карточка видна ≥ 50% дольше 1 с (`IntersectionObserver`); на один мем за сессию один раз; события копятся и уходят **батчем раз в 3 с** одной мутацией (`count` = число новых просмотров, максимум 20 за батч).
- `LIKE` / `REPOST` — по клику, оптимистично (счётчик +1 сразу), повторно на тот же мем в сессии нельзя; отправка с `count: 1`.
- Все реакции идут `source: "web-ui"`; в итоге они попадают в `HypeEvent` и **двигают хайп, а значит и справедливую цену market-maker** — это игровая механика («игрок может раскачать мем»).

**Живые обновления:** UI подписывается `hypeUpdates` только на тикеры **видимых** карточек (не более 50 одновременно); при прокрутке подписки переоформляются с дебаунсом 300 мс.

**Про «вирусится в сети»:** по контракту у нас есть только агрегаты реакций (количество по типам во времени), поэтому радар показывает скорость и затухание хайпа, но **не каскад «кто кому репостнул»**. Если команде нужна визуализация каскада распространения (граф), нужны события реакций с отправителем и «родителем» — это изменение `HypeEvent` и crowd-simulator; вынесено в открытые вопросы (19.3).

### 12a.6 Расширения бэкенда под UI

| Сервис (владелец) | Что добавить | Зачем |
|-------------------|--------------|-------|
| **market-data** (Ренат) | в `Hype`: `velocity`, `trend`, `totals {views, likes, reposts}`; эндпоинт `GET /api/hype/{ticker}/series`; `top-movers?by=velocity` и параметр `offset`; те же поля в SSE-событии `hype` и в батче `GET /api/hype?tickers=` (раздел 10.2, 10.5) | бейдж тренда, живые счётчики, график хайпа, сортировка VIRAL/HOT |
| **meme-service** (Кирилл) | `GET /api/news?ticker=&page=&size=` (новости из Mongo); ручка реакций принимает `X-Internal-Token` и при `meme.reactions.require-token=true` (включается на турнире) без него отвечает `401` — раздел 9.2 | лента событий; защита от накрутки ботами |
| **graphql-bff** (Никита) | запросы `memes(sort)`, `hypeSeries`, `news`; мутация `react`; подписка `hypeUpdates`; поле `Meme.stats`; мутации `placeOrder/cancelOrder`, подписка `quotes`; вызовы notification; **маппинг ошибок** downstream в GraphQL (`extensions.code`, `retryAfterSeconds` при 429); CORS для `http://localhost:5173` в профиле `local` (раздел 12.2) | всё, что нужно двум зонам UI |
| **exchange** (Даник) | дополнительных изменений нет (используются `/api/trades`, `/api/me`, `/api/orderbook`) | — |

Мутация `react` в bff вызывает `meme-service POST /api/memes/{ticker}/reactions` с `X-Internal-Token`, `source=web-ui` и **ограничивает** `count`: для `LIKE`/`REPOST` ≤ 1, для `VIEW` ≤ 20 за вызов; частота — не более 5 вызовов/с на API-ключ.

### 12a.7 Поведение UI (клиентские контракты)

| Ситуация | Поведение |
|----------|-----------|
| Частичный ответ (`errors[].extensions.code = SOURCE_UNAVAILABLE`) | рисуем доступное; на месте недоступного блока — плашка «данные временно недоступны» (цена, хайп, счётчики), страница не падает |
| `RATE_LIMITED` (429) | кнопка заявки блокируется на `retryAfterSeconds`, показывается таймер; без автоповторов |
| `INSUFFICIENT_FUNDS` / `INSUFFICIENT_SHARES` / `INSTRUMENT_DELISTED` | человекочитаемое сообщение рядом с формой |
| Разрыв WebSocket | автопереподключение с экспоненциальной паузой; при потере > 10 с — индикатор «нет связи»; после возврата — повторный запрос снимка (цены, хайп, стакан), а не слепое ожидание событий |
| Делистинг | карточка помечается «снят с торгов», `TradeWidget` отключается, позиции исчезают после обновления; в ленте — карточка остаётся серой с пометкой, реакции отключены |
| Деньги | всегда `Money.minor` из API; в UI форматируется как `minor / 100` с 2 знаками; на сервер уходят только целые minor |
| Пользовательский контент | названия, подписи и **комментарии пришли из внешнего источника** → только как текст (без `dangerouslySetInnerHTML`); `imageUrl` принимается как путь `/images/...` или `http(s)://`; CSP `default-src 'self'; img-src 'self' data:` |
| Лента | загрузка страницы по курсору, виртуализация (в DOM не более ~20 карточек), `loading="lazy"` у картинок, скелетоны; при ошибке страницы — кнопка «повторить» |
| API-ключ | `localStorage`, заголовок `X-API-Key` в каждом запросе (и `connection_init` у WebSocket), не в URL и логах; при `401` — выход на экран входа |
| Зритель без ключа | UI работает в режиме чтения: лента, рынок, радар, поиск, лидерборд доступны; `/portfolio`, `/notifications` и торговая форма предлагают войти |
| Заголовки безопасности (nginx) | CSP, `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, `Referrer-Policy: no-referrer`; ★ `limit_req` на `/graphql` по IP; `/host/` — basic auth (см. [3a.7](#3a-безопасность-spring-security)) |

### 12a.8 ★ Панель ведущего (Кирилл)

Прямые вызовы `POST /admin/*` из браузера небезопасны и упираются в CORS. Для ★-панели nginx проксирует `/admin/viral/*` → `crowd-simulator`, `/admin/news` → `hype-news`, `/admin/emit` → `meme-source` и добавляет `X-Admin-Token` из env nginx-контейнера. Панель доступна только по `/host/` с базовой аутентификацией nginx и **закрыта для игроков** на турнирном стенде.

### 12a.9 Тестирование и разработка без бэкенда

- **Параллельная разработка:** до готовности bff обе зоны работают на моках из `contracts/graphql/schema.graphqls` (`msw` или `@graphql-tools/mock`) и фикстурах `contracts/stubs/graphql/<zone>/*.json`: портфель, рынок, стакан, свечи, лидерборд, страницы ленты, серии хайпа, новости, ошибки `RATE_LIMITED` и `SOURCE_UNAVAILABLE`. Переключение — `VITE_USE_MOCKS=true`.
- **Даник:** Vitest — форматирование денег, форма заявки (валидация, генерация и повторное использование `Idempotency-Key`), блокировка по `429`.
- **Кирилл:** Vitest — логика батча реакций (дебаунс, лимит 20, нет повторных лайков), подписка только на видимые тикеры, курсорная пагинация.
- ★ Playwright смоук на поднятом compose: вход → лента (скролл подгружает страницу) → лайк → счётчик вырос → мем в `/market` → заявка → портфель обновился → лидерборд показывает игрока.
- CI: `npm ci && npm run codegen && npm run build && npm test`; образ `web-ui` в registry на `main`.

### 12a.10 Observability фронтенда

nginx пишет access/error-логи в JSON в stdout → Loki; ★ метрики nginx (`nginx-prometheus-exporter`) → Grafana. Заголовок `traceparent` из браузера не обязателен; сквозной trace начинается в bff.

### 12a.11 Definition of Done

**Даник (каркас + «Биржа»):**
- [ ] Каркас, вход, роутинг, codegen; сборка падает при рассинхроне со схемой.
- [ ] Экраны 1–6 из 12a.4 работают на живом стенде; лидерборд обновляется ≤ 5 с.
- [ ] Поведения `429`, частичный ответ, разрыв WebSocket, делистинг покрыты тестами.
- [ ] `docker compose up` поднимает web-ui на `http://localhost:8000`.

**Кирилл («Лента и вирусность»):**
- [ ] Лента с бесконечным скроллом и сортировками NEW / HOT / VIRAL, 500+ мемов без деградации.
- [ ] Реакции из UI доходят до `HypeEvent` и видны в счётчиках и хайпе (проверка сквозным сценарием).
- [ ] Радар: тренд и график хайпа обновляются в реальном времени; вирусный мем из `POST /admin/viral/{ticker}` появляется в `VIRAL` за ≤ 1 мин.
- [ ] Карточка мема и поиск (автодополнение, фильтры) работают; картинки видны.

---

## 13. Наблюдаемость

Это обязательный минимум: без него проект не допускается к турниру. Инфраструктуру ставит Никита; **инструментирование каждого сервиса — обязанность его владельца**.

### 13.1 Сквозной trace: `POST /api/orders` → Telegram

```
bot ─► exchange POST /api/orders ─► [outbox row + trace_context] ─► Kafka[trades] ─► notification consumer
     ─► RabbitMQ[notify.send] ─► sender ─► Telegram Bot API
```

Требования:

| Что | Как |
|-----|-----|
| Экспорт | OTLP HTTP → `http://otel-collector:4318` (`management.otlp.tracing.endpoint=…/v1/traces`), sampling 100% (для учебного стенда) |
| HTTP | Spring Boot автоматически (Micrometer Tracing + OTel bridge) |
| Kafka | `observation-enabled` у `KafkaTemplate` и listener-контейнера; заголовок `traceparent` |
| **Outbox** | при записи события в outbox сохранять текущий trace context в колонку `trace_context`; публикатор восстанавливает его и кладёт в заголовок Kafka-сообщения |
| RabbitMQ | `spring.rabbitmq.template.observation-enabled` и `listener.simple.observation-enabled`; заголовок `traceparent` в AMQP |
| Исходящие HTTP (Telegram, meme-source, hype-news) | клиент собирается через `RestClient.Builder` / `WebClient.Builder` из контекста Spring (иначе нет propagation) |
| Логи | в каждой записи `trace_id` и `span_id` (MDC) |

Критерий: в Grafana Tempo по `traceId` виден единый trace со span-ами exchange → Kafka → notification → RabbitMQ → Telegram.

### 13.2 Логи

Структурный JSON в stdout (`logging.structured.format.console=logstash`), обязательные поля: `@timestamp`, `level`, `service` (`spring.application.name`), `trace_id`, `span_id`, `message`, плюс бизнес-поля (`ticker`, `orderId`, `playerId`) через MDC где применимо. Alloy/Promtail собирает логи контейнеров → Loki; в Grafana — переход trace → logs по `trace_id`.

### 13.3 Метрики (Micrometer → Prometheus)

Единые правила: имена `snake_case`, префикс — домен сервиса, лейблы — низкой кардинальности (**не** `playerId`/`orderId`; тикер допустим).

| Метрика (ТЗ) | Сервис | Имя |
|--------------|--------|-----|
| Заявки в секунду | exchange | `exchange_orders_total` (rate) |
| Гистограмма времени матчинга | exchange | `exchange_match_duration_seconds` |
| Лаг консьюмеров | все consumers | `kafka_consumer_fetch_manager_records_lag_max` / `…_records_lag` (Spring Kafka + Micrometer) |
| Размер DLQ / DLT | notification / все | `notification_dlq_size`, `kafka_dlt_messages_total{topic}` (счётчик отправок в DLT) |
| Число открытых SSE | market-data | `market_data_sse_open` |
| Circuit breaker | meme-service, notification, bff | `resilience4j_circuitbreaker_state` |
| Стандартные | все | JVM, HTTP (`http_server_requests_seconds`), HikariCP, Kafka client, Lettuce |

Единая договорённость 🆕: каждый consumer при отправке в DLT инкрементирует `kafka_dlt_messages_total{service,topic}` (через общий `DeadLetterPublishingRecoverer`-обёртку из шаблона сервиса).

Безопасность 🆕: `security_auth_failures_total{service,reason}` (из `libs/security-starter`) и структурные логи вызовов `/admin/**` (раздел 3a.9).

### 13.4 Дашборды Grafana (Никита ведёт, владельцы сервисов наполняют)

| Дашборд | Содержимое |
|---------|-----------|
| На каждый бэкенд-сервис (×9) | RED-метрики (rate/errors/duration), JVM, пул БД, специфичные метрики из разделов 7–12 |
| **«Пульт биржи»** | заявки/с, сделки/с, p50/p95/p99 матчинга, лаг Kafka по топикам, размер outbox, DLQ/DLT, открытые SSE, состояние circuit breaker-ов, 429/с, ошибки по сервисам |
| **«Турнир»** | лидерборд (ClickHouse datasource или через market-data), график стоимости топ-10 портфелей во времени, топ сделок, активные вирусные мемы; обновление ≤ 5 с |
| Хаос-день | один экран с метриками всех сценариев (чтобы «Шерлок» находил причину быстро) |

Дашборды хранятся в репо (`deploy/grafana/dashboards/*.json`) и подгружаются provisioning-ом.

### 13.5 Алерты (Prometheus rules → Grafana Alerting / Alertmanager)

| Алерт | Условие (ориентир) |
|-------|--------------------|
| Рост лага Kafka | `records_lag_max > 1000` в течение 1 мин |
| Всплеск 401/403 🆕 | `sum(rate(security_auth_failures_total[1m])) > 20` в течение 2 мин |
| Рост DLQ/DLT | `increase(kafka_dlt_messages_total[2m]) > 0` или `notification_dlq_size > 0` 1 мин |
| p99 матчинга | `histogram_quantile(0.99, …exchange_match_duration_seconds…) > 0.05` 2 мин |
| Открытый circuit breaker | `resilience4j_circuitbreaker_state{state="open"} == 1` |
| Outbox растёт | `exchange_outbox_pending > 100` 30 с |
| Сервис недоступен | `up == 0` 30 с |
| Расхождение лидерборда | `market_data_reconcile_diff_players > 0` |

Канал доставки алертов — Telegram-чат команды или просто панель Alerting в Grafana (достаточно для оценки «алерты сработали в хаос-день»).

---

## 14. Тестирование

| Уровень | Требования | Кто |
|---------|-----------|-----|
| **Unit** | Стакан: частичное исполнение, отмена, рыночная заявка без встречной, приоритет «цена-время», self-trade. ★ property-based (jqwik): «деньги и акции не появляются и не исчезают» — сумма балансов+резервов и суммарные акции инвариантны при любой последовательности команд | Даник |
| **Интеграция (Testcontainers)** | Postgres, Mongo, Redis, Kafka, RabbitMQ, Elasticsearch, ClickHouse — на тех сервисах, которые их используют. Контейнеры переиспользуются (`reuse`/singleton) для скорости | каждый |
| **Внешние API → WireMock** | MemeSource, HypeNews, Telegram: нормальный ответ, задержка, таймаут, `500`, `429`. Заглушки лежат в `contracts/stubs/` | Кирилл, Даник2 |
| **GraphQL** | `GraphQlTester`; сценарии: полный ответ, один источник упал → частичный; число HTTP-вызовов = 3 на портфель из 20 позиций | Никита |
| **Контрактные** | round-trip сериализация каждого record из `contracts` (фикстуры ↔ records); консьюмеры проверяются фикстурами | все |
| **Безопасность** 🆕 | `spring-security-test` + IT: `401` без/с неверным/отозванным ключом, `403` на `/admin/**` и `/internal/**` для игрока, игрок не видит чужие заявки, ключ не в логах, GraphQL аноним vs игрок, WebSocket `connection_init` — полный список в 3a.8 | каждый владелец (свой сервис), Никита (стартер) |
| **Нагрузка (Gatling, Java DSL)** | сценарии: (1) 100 параллельных заявок на весь баланс; (2) устойчивый поток заявок 100–500 rps; (3) спамер 1000 rps (упирается в 429); (4) SSE-клиенты, включая медленного. Результаты (p95/p99, ошибки) приложены в `docs/` | Даник (exchange), Никита (общие) |
| **Хаос** | скрипты в `scripts/chaos/*.sh` (раздел 16) | Никита + владельцы |

Покрытие в процентах **не** меряем. Критерий — каждая строка матрицы «граблей» (раздел 15) закрыта конкретным автотестом или хаос-сценарием.

Именование тестов: `*Test` (unit), `*IT` (интеграция с контейнерами), `*Chaos`/скрипты отдельно. CI запускает unit + IT на PR; Gatling — вручную/по расписанию.

---

## 15. Матрица «граблей»

| # | Проблема | Сервис / владелец | Как решаем | Как проверяем |
|---|----------|-------------------|-----------|---------------|
| 1 | Двойная трата: две заявки одновременно на одни деньги | exchange / Даник | атомарное резервирование в исполнителе тикера + `CHECK` на балансе в БД | IT/Gatling: 100 параллельных заявок на весь баланс → принята ровно одна |
| 2 | Потеря события между БД и Kafka | exchange / Даник | transactional outbox | хаос: Kafka лежит 2 мин → ни одна сделка не потеряна (сверка `trades` в БД и в топике по `sequence`) |
| 3 | Клиент повторил запрос по таймауту | exchange / Даник | `Idempotency-Key` + таблица ключей | IT: тот же ключ → та же заявка, `Idempotent-Replayed: true`, баланс списан один раз |
| 4 | Дубли сообщений | notification, market-data / Даник2, Ренат | дедуп по `notificationId` (PG), `trade_id` (ReplacingMergeTree + LRU) | IT: повторная доставка → одно сообщение в WireMock-Telegram и одна сделка в ClickHouse |
| 5 | Порядок событий | market-data, exchange / Ренат, Даник | ключ партиции = тикер, `sequence` по тикеру | IT/метрика: свечи сходятся с суммой сделок, `out_of_order_total = 0` |
| 6 | Ядовитое сообщение в Kafka | все consumers | `ErrorHandlingDeserializer` + `DeadLetterPublishingRecoverer` → `<topic>.DLT` | IT: битый JSON в топик → в DLT, следующее сообщение обработано, лаг не растёт |
| 7 | N+1 в GraphQL | graphql-bff / Никита | `@BatchMapping` + батч-ручки `memes/batch`, `hype?tickers=` | `GraphQlTester` + трейс: портфель из 20 позиций = 3 HTTP-вызова |
| 8 | Медленный SSE-клиент | market-data / Ренат | ограниченный буфер на клиента, drop-oldest/latest, отключение зависших | тест: клиент читает раз в 10 с → память не растёт, метрика drops > 0 |
| 9 | Рассинхрон Mongo и Elasticsearch | meme-service / Кирилл | Mongo — источник истины, асинхронная индексация, `reindex` одной командой | IT: новый мем находится поиском ≤ N с; удалить индекс → `POST /admin/search/reindex` → поиск работает |
| 10 | Построчные вставки в ClickHouse | market-data / Ренат | batch-вставка по размеру или времени | метрика `clickhouse_insert_batches` vs `rows`; IT: 10 000 сделок → ≤ 20 вставок |
| 11 | Капризный внешний API | meme-service, notification / Кирилл, Даник2 | таймауты, ретраи с джиттером, circuit breaker, деградация | WireMock: задержки/500 → CB открывается, сервис отвечает, алерт срабатывает |

---

## 16. Хаос-день

Перед турниром систему под нагрузкой ломают **без предупреждения**. Команда ищет причину по дашбордам/трейсам, чинит, пишет постмортем (полстраницы: что увидели → как нашли → что поменяли → что сделать, чтобы не повторилось) в `docs/postmortems/`.

| Сценарий | Как ломаем | Ожидаемое поведение | Владелец реакции | Где видно |
|----------|-----------|--------------------|------------------|-----------|
| Kafka недоступна 2 мин | `docker compose stop kafka` → через 2 мин `start` | заявки принимаются; `exchange_outbox_pending` растёт; после подъёма всё доехало без потерь, `sequence` без пропусков | Даник | «Пульт биржи», Kafka UI |
| HypeNews отвечает за 5 с | `POST hype-news /admin/config {latencyMs:5000}` | circuit breaker открылся, meme-service работает без новостей, алерт пришёл | Кирилл | метрика CB, алерт |
| Redis недоступен | `docker compose stop redis` | exchange: лимитер ведёт себя согласно ADR (пропускает/не пропускает); market-data: SSE деградирует предсказуемо, лидерборд читается из памяти/ClickHouse | Даник, Ренат | алерт, ADR |
| Дубли в RabbitMQ | republish сообщений из `notify.send` (скрипт) | ни одного двойного уведомления в Telegram (WireMock/реальный бот) | Даник2 | `notification_dedup_skipped_total` |
| Битое сообщение в `trades` | `scripts/chaos/poison-trades.sh` | в `trades.DLT`; consumers не встали; лаг не растёт | Ренат, Даник2 | `kafka_dlt_messages_total`, лаг |
| Индекс Elasticsearch удалён | `curl -XDELETE :9200/memes-v1` | поиск восстановлен одной командой `POST /admin/search/reindex` | Кирилл | поиск в GraphiQL |
| exchange перезапускается посреди торгов | `docker restart exchange` | стакан восстановлен из открытых заявок; балансы = сумма сделок (сверка через reconcile) | Даник | reconcile diff = 0 |
| Бот-спамер 1000 rps | Gatling/скрипт | упирается в `429`+`Retry-After`; остальные игроки не замечают (p99 матчинга в норме) | Даник | `exchange_rate_limited_total`, p99 |

Все сценарии оформляются скриптами в `scripts/chaos/` (Никита собирает, владельцы проверяют своё).

---

## 17. Java 25: где что применяем

Применяется там, где реально упрощает код; preview — флаг `--enable-preview` только в нужном модуле (★).

| Возможность | Где | Владелец |
|-------------|-----|----------|
| **Records** | все события (`contracts`) и DTO | все |
| **Sealed + pattern `switch`** | `sealed interface OrderCommand permits PlaceLimit, PlaceMarket, Cancel` — исполнитель стакана без `default`; опционально модель событий/результатов (`MatchResult`) | Даник |
| **Virtual threads** | `spring.threads.virtual.enabled=true` в exchange и notification; HTTP-вызовы bot-starter; crowd-simulator | Даник, Даник2, Ренат |
| **Scoped Values** | контекст игрока и API-ключа внутри исполнителя заявок вместо `ThreadLocal` | Даник |
| **Stream Gatherers** | `Gatherers.windowSliding(n)` в индексе хайпа (market-data), скользящее среднее в стратегии бота | Ренат, Даник2 (бот) |
| **Structured Concurrency** (preview ★) | `GET /api/portfolio?enrich=true` в exchange: параллельно цены и данные мемов, ошибка одного отменяет остальные | Даник |
| **Compact source files, `void main()`** | `bot-starter/Bot.java`, запуск `java Bot.java` | Даник2 |

---

## 18. Турнир, бот-стартер, план работ, Definition of Done

### 18.1 Правила турнира (для ботов)

60 минут торгов, побеждает бот с самым дорогим портфелем (`cash + Σ qty·lastPrice`). У каждого один бот, один API-ключ и 10 000 HYP. Только публичное API: REST (заявки), SSE (котировки), аналитика (`market-data`), поиск (`meme-service`). Прямой доступ к БД/Kafka — дисквалификация. Лимит 10 заявок/с; бот обязан обрабатывать `429` + `Retry-After`. События случаются без объявления (вирусный мем, бан/делистинг, новый листинг). Код менять можно в двух перерывах по 5 минут. Перед финалом — два тренировочных раунда по 20 минут. Лидерборд — Grafana «Турнир»; итог сверяется с exchange (`reconcile`).

### 18.2 Что нужно участникам (публичный API ботов)

| Назначение | Эндпоинт |
|-----------|----------|
| Регистрация игрока (организаторы) | `POST exchange /admin/players` → `apiKey` |
| Заявки | `POST/DELETE/GET exchange /api/orders`, `GET /api/portfolio`, `GET /api/orderbook/{ticker}`, `GET /api/instruments` |
| Котировки | `GET market-data /api/quotes/stream` (SSE), `/api/quotes`, `/api/candles/{ticker}` |
| Аналитика | `GET market-data /api/analytics/top-movers`, `/api/hype/{ticker}`, `/api/hype?tickers=…` |
| Поиск мемов | `GET meme-service /api/memes/search`, `/api/memes/{ticker}` |
| Лидерборд | `GET market-data /api/leaderboard` |

### 18.3 Бот-стартер (Даник2)

`bot-starter/Bot.java` — один файл (`void main()`, `java.net.http.HttpClient`), демонстрирует: чтение портфеля, SSE-котировки, постановку лимитной заявки с `Idempotency-Key`, обработку `429` по `Retry-After`, простую стратегию (скользящее среднее через `Gatherers.windowSliding`). Каждый член команды делает **свой** бот на его основе.

### 18.4 План работ и вехи

Сроки не фиксируются (зависят от длительности курса), порядок — да.

| Веха | Содержание | Критерий готовности |
|------|-----------|--------------------|
| **M0. Контракты и скелет** | `contracts`, OpenAPI-скелеты, compose-инфра, шаблон сервиса, CI | все 10 модулей собираются; инфра поднимается; фикстуры в Kafka вбрасываются |
| **M1. Скелеты + заглушки** | каждый сервис стартует, `/actuator/health`, Swagger, подключение к своей инфре; заглушки (WireMock) в `contracts/stubs` | `docker compose up` поднимает всё; сервисы «зелёные» |
| **M2. Вертикальные срезы** | см. 18.5 | сквозной сценарий работает |
| **M3. Грабли + тесты** | матрица раздела 15, юниты стакана, Testcontainers | все 11 строк закрыты тестами |
| **M4. Наблюдаемость** | сквозной trace, метрики, дашборды, алерты | trace до Telegram; алерты срабатывают в ручных проверках |
| **M5. Хаос-тренировка** | все сценарии из раздела 16, постмортемы | каждый сценарий проходит |
| **M6. Тренировочные раунды ×2** | боты команды на стенде | лидерборд сходится с exchange |
| **M7. Финал** | турнир, защита (5 мин на стратегию бота + защита архитектуры) | |

### 18.5 Вертикальные срезы (порядок интеграции)

| Срез | Цепочка | Кто участвует | Можно начать до готовности остальных? |
|------|---------|---------------|--------------------------------------|
| **A. Листинг** | meme-source → meme-service → `memes` → exchange (инструмент + 10 000 акций MM) | Кирилл, Даник | Да: exchange тестируется фикстурой `MemeListed`; meme-service — против WireMock meme-source |
| **B. Торговля** | бот/MM → exchange → outbox → `trades` → market-data (свечи, SSE, лидерборд) | Даник, Ренат | Да: market-data — фикстурами `TradeExecuted`; exchange — без market-data вообще |
| **C. Хайп** | crowd-simulator → meme-service → `hype` → market-data → market-maker | Ренат, Кирилл, Даник | Да: crowd-sim — против stub `reactions`; MM — против stub `/api/hype` |
| **D. Новости и делистинг** | hype-news → meme-service → `news`/`MemeDelisted` → exchange (закрытие позиций), notification (NEWS) | Ренат, Кирилл, Даник, Даник2 | Да: на фикстурах и admin-ручках |
| **E. Уведомления** | `trades` → notification → RabbitMQ → Telegram | Даник2 | Да: фикстуры + WireMock Telegram |
| **F. Экраны (API)** | graphql-bff ← exchange + meme-service + market-data + notification | Никита | Да: WireMock-stubs всех четырёх |
| **G1. UI «Биржа»** 🆕 | web-ui → graphql-bff (+ `/images` → meme-source) | Даник | Да: моки из GraphQL-схемы (12a.9); интеграция — когда bff отдаёт реальные данные |
| **G2. UI «Лента и вирусность»** 🆕 | web-ui → graphql-bff → meme-service + market-data (hype, series, news) | Кирилл, Ренат, Никита | Да: моки; для живых данных нужны `velocity/trend/totals` в market-data и `memes(sort)`, `react`, `hypeUpdates` в bff |
| **H. Безопасность** 🆕 | `libs/security-starter` → цепочки во всех сервисах | Никита + все | Да: стартер с режимом `disabled` для тестов, затем включение по сервисам |

### 18.6 Definition of Done для сервиса

Сервис считается готовым, когда:

- [ ] Все эндпоинты из раздела совпадают с OpenAPI в `contracts/openapi/` (и Swagger UI) — отклонения оформлены PR в `contracts`.
- [ ] События соответствуют records; фикстуры и round-trip-тесты есть.
- [ ] Грабли из раздела 15, относящиеся к сервису, закрыты автотестами.
- [ ] Интеграционные тесты на Testcontainers зелёные в CI.
- [ ] Метрики, JSON-логи, трейсы (включая Kafka/RabbitMQ), дашборд сервиса.
- [ ] Образ собирается в CI; сервис есть в `docker-compose.yml` с healthcheck.
- [ ] ADR по ключевым решениям (список — 19.2).
- [ ] Хаос-сценарии сервиса пройдены; постмортемы (если были) написаны.
- [ ] PR-ы отревьюены не владельцем.
- [ ] Безопасность: `SecurityFilterChain` соответствует матрице 3a.3, тесты 401/403 зелёные, секреты только из env.

---

## 19. Допущения и открытые вопросы

### 19.1 Допущения, добавленные поверх ТЗ (🆕) — нужно подтвердить командой

| # | Допущение | Зачем |
|---|-----------|-------|
| 1 | Деньги — `long` в minor (0.01 HYP) | единый формат без ошибок округления |
| 2 | Топик `players` (`PlayerRegistered`, compacted) | market-data и лидерборду нужны имена и стартовый баланс, не обращаясь в exchange |
| 3 | `TradeExecuted.kind = DELISTING_SETTLEMENT` + игрок `SYSTEM` | закрытие позиций при делистинге видно в потоке сделок → лидерборд/сверка восстанавливаются только из `trades` |
| 4 | Первичные 10 000 акций зачисляются market-maker | у стакана всегда есть продавец |
| 5 | `GET /api/me` в exchange | notification и bff узнают игрока по ключу без доступа к чужой БД |
| 6 | Батч-ручки `GET /api/memes/batch`, `GET /api/hype?tickers=` | решают N+1 в bff (3 вызова вместо 21) |
| 7 | `GET /api/instruments`, `GET /api/quotes`, `GET /api/leaderboard` | нужны ботам, MM и экрану турнира |
| 8 | Ответ `POST /api/orders` — после матчинга (синхронно) | боту не нужно поллить |
| 9 | Привязка Telegram через код + `/start <code>`, long polling | не нужен публичный URL |
| 10 | MM-ключ с повышенным лимитом (50 rps) | MM иначе упирается в 10 rps при котировании многих тикеров |
| 11 | Монорепо + Gradle | скорость параллельной работы и единые контракты |
| 12 | `traceparent` хранится в outbox | сквозной trace через Kafka |
| 13 | Новости ссылаются на мем через `externalMemeId` (id MemeSource) | HypeNews — внешняя система и не знает наших `memeId`/тикеров |
| 14 | Стартовая цена листинга = 10.00 HYP (1000 minor), настраивается | рабочий диапазон цен для ботов |
| 15 | Фронтенд `web-ui` — отдельный сервис (React SPA + nginx), ходит только в graphql-bff | UI нужен команде; ТЗ его не требовало |
| 16 | Мутации `placeOrder/cancelOrder`, подписка `quotes` и вызовы notification в bff — **обязательны**, не ★ | без них UI не может торговать и показывать live-цены |
| 17 | `imageUrl` = путь `/images/...`, nginx web-ui проксирует на meme-source | браузер не видит docker-имена сервисов |
| 18 | Ошибки downstream мапятся в GraphQL `extensions.code` (+ `retryAfterSeconds`) | UI должен корректно реагировать на 429 и ошибки заявок |
| 19 | Фронтенд делят Даник (каркас + «Биржа» + уведомления) и Кирилл («Лента и вирусность»); один репозиторий `web-ui`, границы через `features/<zone>/public.ts` | параллельная работа без конфликтов |
| 20 | Реакции из UI → `HypeEvent` (`source=web-ui`); тренд/скорость хайпа и накопленные счётчики считает market-data | живая лента и радар вирусности |
| 21 | Spring Security + общий `libs/security-starter`; stateless, ключи хранятся хэшем; аноним читает публичные данные (лента, рынок, лидерборд) | безопасность по ТЗ проекта и удобство зрителей |
| 22 | Проект называется **LOLance** (в исходном ТЗ — «LOLance»); пакеты `io.lolance.*` | переименование |

### 19.2 ADR, которые должны появиться (по владельцам)

| Владелец | ADR |
|----------|-----|
| Даник | модель резервирования (особенно BUY MARKET); self-trade; лимитер (окно/bucket) и поведение при недоступном Redis; формула справедливой цены MM; восстановление стакана; формат и ротация API-ключей; стек фронтенда (React SPA vs Thymeleaf+htmx), хранение ключа в браузере |
| Даник2 | схема ретраев и DLQ; дедупликация; ограничитель частоты Telegram; отложенные сообщения (TTL vs плагин) |
| Никита | состав стека наблюдаемости; sampling; стратегия N+1 (`@BatchMapping` vs DataLoader); обработка частичных ответов; модель безопасности (stateless/CSRF off, кэш верификации ключей, анонимный доступ к публичным данным) |
| Кирилл | модель консистентности Mongo↔ES; генерация тикеров; outbox для meme-service (да/нет); параметры CB; UX ленты (виртуализация, батч реакций, подписки на видимые тикеры) |
| Ренат | формула хайп-индекса; модель дедупликации в ClickHouse; backpressure SSE; пересчёт лидерборда |

### 19.3 Открытые вопросы

1. Нужны ли ограничения «min tick»/шаг цены или любые целые minor допустимы?
2. Должны ли реакции (`HypeEvent`) учитываться по пользователям (уникальность) или достаточно агрегатов? (сейчас — агрегаты)
3. Нужна ли аутентификация market-data/meme-service по ключу в турнире (защита от бот-спама на аналитике)? Механика уже есть: `lolance.security.api-key.require=true` (раздел 3a.3).
4. Выдача API-ключей участникам: ручной `POST /admin/players` организатором или самообслуживание?
5. Часовой пояс для вечернего дайджеста (по умолчанию `Europe/Luxembourg`, конфиг).
6. Реальный Telegram-бот на стенде или `LogSender` по умолчанию (профиль)?
7. Фронтенд: React SPA (рекомендовано) или облегчённый Thymeleaf+htmx? Нужна ли ★ панель ведущего?
8. Нужен ли UI для людей-игроков в турнире (торговать руками) или он только для зрителей и разработки?
9. Нужна ли в «Радаре вирусности» визуализация **каскада** распространения (граф «кто кому репостнул»)? Тогда `HypeEvent` и crowd-simulator должны нести отправителя и «родителя» реакции (сейчас только агрегаты).
10. Реакции из UI двигают хайп и, значит, цену: оставляем это игровой механикой или ограничиваем (лимиты на игрока, исключить реакции живых игроков из индекса)?

---

## 20. Критерии оценки → что делает каждый

| Критерий (баллы) | Что смотрят | Основной вклад |
|------------------|-------------|----------------|
| **Функциональность (25)** | сквозной сценарий, ТЗ закрыто | все по своим сервисам; интеграция срезов 18.5 — совместно |
| **Надёжность (20)** | грабли закрыты, хаос-день пройден | владельцы по матрице 15 и таблице 16 |
| **Тесты (15)** | стакан, Testcontainers, нагрузка | Даник (стакан, Gatling), каждый — IT своего сервиса |
| **Наблюдаемость (15)** | trace, дашборды, алерты | Никита (платформа) + владельцы (инструментирование) |
| **Код и архитектура (15)** | читаемость, границы, Java 25, ADR, безопасность (Spring Security) | все; ревью не владельцем |
| **Деплой (10)** | CI зелёный, `docker compose up` с нуля | Никита (+ дежурство по очереди) |
| **Бонус: турнир (+5)** | топ-3 | боты каждого |

Номинации для настроения: «Волк с Уолл-стрит», «Неубиваемый», «Шерлок», «Лучший дашборд», «Баг проекта», «Полный стонкс».
