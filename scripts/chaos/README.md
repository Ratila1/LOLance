# Chaos-сценарии exchange

Скрипты для «хаос-дня» exchange-service: проверяют поведение биржи при падении
инфраструктуры и при перегрузке. Соответствуют `EXCHANGE_TODO.md` п. 4.1–4.2
(и п. 4.5), `services/exchange-service/PLAN_DANIK.md` §15, ADR-0001 (outbox),
ADR-0002 (rate limit), ADR-0003 (рестарт).

Каждый скрипт:

* идемпотентен (повторный запуск даёт тот же сценарий, инфраструктура при
  необходимости возвращается в исходное состояние до начала теста);
* печатает шаги и таймстемпы в UTC, помечает проверки `PASS` / `FAIL` / `WARN`;
* завершается кодом `0` (все проверки прошли) или `1` (хотя бы одна упала);
* ничего не удаляет из БД и не меняет конфиги — только останавливает/запускает
  контейнеры и создаёт заявки через публичный API.

## Что нужно

| Требование | Зачем |
|---|---|
| bash 4.4+ (Git Bash / WSL / Linux) | сами скрипты |
| `curl` | запросы к exchange |
| `docker` (доступ к демону) | `stop` / `start` / `restart` / `exec` контейнеров |
| `jq` (**рекомендуется**) | точный разбор JSON; без него reconcile-diff в `restart-mid-trading.sh` пропускается |
| `awk`, `sed`, `diff`, `xargs` | POSIX-утилиты, есть в Git Bash и Linux |
| Prometheus + Grafana | метрики: `exchange_outbox_pending`, p99 матчинга, счётчики лимитера |

Стенд:

```bash
# инфра + сервисы
docker compose -f deploy/docker-compose.yml up -d

# плюс наблюдаемость (Prometheus/Grafana/OTel/Tempo)
docker compose -f deploy/docker-compose.yml \
               -f deploy/docker-compose.observability.yml up -d
```

Дашборд «LOLance Exchange» подхватывается Grafana автоматически
(`deploy/observability/grafana/dashboards/exchange.json`), алерты —
`ExchangeOutboxBacklog` и `ExchangeMatchP99High`.

## Общие переменные окружения

Все переменные необязательные, кроме `API_KEY` (и `INTERNAL_TOKEN` для
reconcile). Значения по умолчанию совпадают с `deploy/docker-compose.yml`.

| Переменная | По умолчанию | Смысл |
|---|---|---|
| `EXCHANGE_URL` | `http://localhost:8081` | базовый URL exchange |
| `PROM_URL` | `http://localhost:9090` | Prometheus (без него часть проверок помечается `WARN`/`SKIPPED`) |
| `API_KEY` | — | **обязательна**: `X-API-Key` игрока, от имени которого идёт трафик |
| `ADMIN_TOKEN` | — | `X-Admin-Token`; позволяет создавать игроков (`PLAYER_COUNT`) |
| `INTERNAL_TOKEN` | `change-me-internal-token` | `X-Internal-Token` для `/internal/reconcile/portfolios` |
| `TICKER` | первый `TRADING` из `/api/instruments` | тикер под нагрузкой |
| `CONTAINER_EXCHANGE` | `exchange-exchange` | контейнер exchange |
| `CONTAINER_KAFKA` | `kafka` | контейнер Kafka |
| `CONTAINER_REDIS` | `redis` | контейнер Redis |
| `CONTAINER_POSTGRES` | `postgres` | контейнер PostgreSQL (проверка `trades.sequence`) |
| `DB_USER` / `DB_NAME` | `exchange` / `exchange` | доступ для `psql` внутри контейнера Postgres |
| `COMPOSE_PROJECT_NAME` | определяется по label контейнера | compose-проект стенда |

Как получить `API_KEY` (пример):

```bash
# 1. Создать игрока (нужен ADMIN_TOKEN)
curl -sS -X POST http://localhost:8081/admin/players \
  -H 'Content-Type: application/json' \
  -H "X-Admin-Token: change-me-admin-token" \
  -d '{"displayName":"chaos-bot","kind":"PLAYER"}'
# -> {"playerId":"...","apiKey":"..."}

# 2. Проверить, что есть тикер в статусе TRADING
curl -sS http://localhost:8081/api/instruments -H "X-API-Key: $API_KEY"

# 3. Выставить тикер вручную, если автоопределение не подходит
export TICKER=DOGE
```

`PLAYER_COUNT` (только `kafka-down.sh`) создаёт дополнительных игроков через
`/admin/players`, если задан `ADMIN_TOKEN`; иначе ключ повторяется, и все
заявки идут от одного субъекта rate limit.

## Сценарии

### 4.1 `kafka-down.sh` — Kafka недоступна ~2 минуты

```bash
API_KEY=... bash scripts/chaos/kafka-down.sh
KAFKA_DOWN_SECONDS=30 API_KEY=... bash scripts/chaos/kafka-down.sh   # быстрый прогон
```

Что делает:

1. Приводит Kafka в состояние `running` (baseline), снимает `exchange_outbox_pending`.
2. Останавливает контейнер Kafka.
3. `KAFKA_DOWN_SECONDS` (по умолчанию 120) создаёт заявки через API и каждые
   `POLL_INTERVAL_SECONDS` читает `exchange_outbox_pending` и
   `exchange_outbox_publish_lag_seconds` (Prometheus, иначе
   `/actuator/prometheus`).
4. Запускает Kafka, ждёт готовности брокера и дренажа outbox
   (`KAFKA_DRAIN_TIMEOUT_SECONDS`, по умолчанию 180).
5. Проверяет `trades.sequence` на дыры (если доступен `psql` в контейнере Postgres).

Ожидаемый результат:

* заявки продолжают создаваться при мёртвой Kafka (`accepted > 0`);
* `exchange_outbox_pending > 0` и `exchange_outbox_publish_lag_seconds > 0`, пока Kafka лежит;
* после старта Kafka `exchange_outbox_pending` возвращается в `0`, лаг ≤ 30 с;
* `trades.sequence` без дыр, счётчик DLT не растёт.

Если проверка лага помечена `SKIPPED` — метрика
`exchange_outbox_publish_lag_seconds` ещё не экспортируется (TODO п. 2.1).
Если `WARN` про `psql` — контейнер Postgres назван иначе или другие креды,
проверка последовательности пропущена (остальные проверки валидны).

### 4.2 `restart-mid-trading.sh` — рестарт exchange посреди торгов

```bash
API_KEY=<ключ игрока> \
SELLER_API_KEY=<BOOTSTRAP_MM_API_KEY> \
INTERNAL_TOKEN=change-me-internal-token \
bash scripts/chaos/restart-mid-trading.sh
```

Что делает:

1. Ставит «якорную» LIMIT BUY-заявку по цене `SEED_PRICE_MINOR` (по умолчанию 1),
   пытается провести сделку SELL от `SELLER_API_KEY` (по умолчанию — ключ
   bootstrap-market-maker, у него есть акции), крутит поток заявок
   `TRADING_SECONDS`.
2. Снимает снимок: портфель покупателя, статус якорной заявки, стакан,
   количество сделок, `/internal/reconcile/portfolios`.
3. `docker restart <exchange>` и ожидание `/actuator/health` (до
   `RESTART_TIMEOUT_SECONDS`).
4. Повторно снимает те же данные и сравнивает.

Ожидаемый результат:

* `balanceMinor` / `reservedMinor` / `positions` покупателя не изменились;
* якорная заявка осталась `OPEN`/`PARTIALLY_FILLED` с тем же `filledQuantity`
  (стакан пересобран из `orders`, ADR-0003);
* новая заявка после рестарта всё ещё матчится (`filledQuantity > 0`);
* **reconcile diff = 0**: ни одна строка `/internal/reconcile/portfolios` не
  изменилась между снимками. Diff — число различающихся строк (сравнение по
  `playerId`, `displayName`, `kind`, `balanceMinor`, `reservedMinor`);
  дополнительно проверяется инвариант `reservedMinor <= balanceMinor`.

Требуется `jq` для вычисления diff — без него печатается только сырой ответ и
сравнение помечается `SKIPPED` (`WARN`). Если у продавца нет акций тикера,
проверка матчинга после рестарта пропускается с `WARN`, но проверки портфеля,
стакана и reconcile выполняются.

### 4.3 `flood-1000rps.sh` — бот на ~1000 rps

```bash
API_KEY=... bash scripts/chaos/flood-1000rps.sh
RPS=200 FLOOD_SECONDS=15 API_KEY=... bash scripts/chaos/flood-1000rps.sh   # слабее машина
```

Что делает: параллельный цикл `curl` (`CONCURRENCY` процессов, волны по
`WAVE_SIZE` каждые `WAVE_SLEEP` секунд) шлёт `POST /api/orders` от одного ключа
`FLOOD_SECONDS` секунд, собирает HTTP-коды и `Retry-After`, затем читает
p50/p95/p99 `exchange_match_duration_seconds` из Prometheus.

Ожидаемый результат:

* часть запросов получает `429`, **у каждого 429 есть `Retry-After`**
  (контракт §7.3, `exchange_rate_limited_total`);
* p99 матчинга `< P99_MAX_SECONDS` (по умолчанию 0.5 с);
* `5xx` и обрывы соединения — только предупреждение (429 — ожидаемый контракт,
  5xx — повод смотреть логи и `@ExceptionHandler`).

На Windows/Git Bash реальная скорость упирается в spawn процессов: скрипт
печатает `achieved_rps` и предупреждает, если она сильно ниже цели. Для
честных 1000 rps запускайте в WSL/Linux. Если p99 помечен `SKIPPED` — в окне
не было ни одного матча (весь трафик отклонён лимитером) или Prometheus
недоступен.

Заявки, которые прошли лимит, остаются в стакане (LIMIT BUY по
`FLOOD_PRICE_MINOR`, по умолчанию 1) — это ожидаемо и видно на панели
orderbook depth; чистить их не нужно.

### 4.4 `redis-down.sh` — Redis недоступен (ADR-0002)

```bash
API_KEY=... bash scripts/chaos/redis-down.sh
```

Что делает:

1. Baseline-проба (`BASELINE_PROBE_SECONDS`) при живом Redis.
2. Останавливает Redis и `PROBE_SECONDS` (20 с, ~4 rps — ниже лимита 10 rps)
   шлёт заявки, классифицируя ответы: `2xx` / `429` / прочие `4xx` /
   `5xx`+обрыв.
3. Ждёт роста `exchange_rate_limit_redis_unavailable_total`.
4. Поднимает Redis, проверяет восстановление, делает burst на `LIMITER_BURST`
   запросов (ожидаются 429 уже от Redis-лимитера,
   `exchange_rate_limited_total{source="redis"}` растёт), затем убеждается, что
   fallback-счётчик перестал расти.

Ожидаемый результат (fail-open с локальным бакетом):

* при мёртвом Redis **нет 5xx** и часть запросов обслуживается (`ok > 0`) —
  биржа не превращает отказ Redis в отказ торгов;
* часть запросов отклоняется локальным лимитером (429), если бакет исчерпан;
* `exchange_rate_limit_redis_unavailable_total` растёт;
* после восстановления 429 снова атрибутируются `source="redis"`, fallback
  стабилен.

## Запуск из CI / проверка стенда

```bash
# только быстрая проверка синтаксиса (без стенда)
for f in scripts/chaos/*.sh; do bash -n "$f"; done
```

Скрипты не запускаются в unit-тестах: им нужен живой compose-стенд. Для CI это
отдельная стадия с `docker compose up -d` и `API_KEY` из `/admin/players`.

## Диагностика

| Симптом | Что проверить |
|---|---|
| `docker container 'kafka' not found` | имена контейнеров (`docker ps`), `CONTAINER_*`, `COMPOSE_PROJECT_NAME` |
| `GET /api/instruments returned HTTP 401` | `API_KEY` пустой/неверный |
| `no TRADING instrument found` | нет листинга мема; создайте инструмент или задайте `TICKER` |
| Всё `SKIPPED` по метрикам | не поднят Prometheus или сервис недоступен: `curl $EXCHANGE_URL/actuator/prometheus` |
| `exchange_outbox_publish_lag_seconds` отсутствует | TODO п. 2.1 ещё не реализован; проверка лага пропускается |
| reconcile `SKIPPED` | нет `jq` или `INTERNAL_TOKEN` не совпадает с `INTERNAL_TOKEN` в compose |

## Соответствие алертам

| Сценарий | Алерт |
|---|---|
| `kafka-down.sh` | `ExchangeOutboxBacklog` (`exchange_outbox_pending > 100`, 5m) |
| `flood-1000rps.sh` | `ExchangeMatchP99High` (p99 `exchange_match_duration_seconds > 0.5s`, 5m) |
| `redis-down.sh` | нет отдельного алерта; смотрите `exchange_rate_limit_redis_unavailable_total` на дашборде |
