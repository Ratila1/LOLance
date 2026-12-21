# Нагрузочные тесты LOLance (k6)

Набор k6-сценариев для всех HTTP-сервисов проекта и отдельные сценарии для
определения максимального RPS `exchange-service` и `market-maker`.

## Что покрыто

| Сервис | Скрипт | Что нагружает |
|---|---|---|
| `exchange-service` (8081) | `services/exchange.js` | `GET /api/quotes`, `/api/instruments`, `/api/instruments/{ticker}`, `/api/orderbook/{ticker}`, `/api/trades`, `/api/portfolio`, `/api/orders`, `/api/me`, `/internal/reconcile/portfolios`; `POST /api/orders` + `DELETE /api/orders/{orderId}`; в setup — `POST /admin/players` и `POST /admin/instruments` |
| `exchange-service` — max RPS | `scenarios/exchange-rps.js` | тот же смешанный (`mixed`) или только читающий (`read`) профиль в режиме ramp-arrival-rate / фиксированного RPS |
| `market-data-service` (8083) | `services/market-data.js` | `GET /api/quotes`, `/api/candles/{ticker}`, `/api/hype/{ticker}`, `/api/hype?tickers=`, `/api/hype/{ticker}/series`, `/api/analytics/top-movers`, `/api/leaderboard` |
| `market-maker` (8093) | `services/market-maker.js` | все входящие HTTP-эндпоинты: `/actuator/health`, `/actuator/health/liveness`, `/actuator/health/readiness`, `/actuator/info`, `/actuator/prometheus` |
| `market-maker` — max RPS | `scenarios/market-maker-rps.js` | ramp-arrival-rate / фиксированный RPS по actuator-эндпоинтам; в teardown выводит дельту фоновых метрик `mm_orders_placed_total` и `mm_cycle_finished_total` |
| `notification-service` (8084) | `services/notification-service.js` | `GET /api/subscriptions`, `GET /api/telegram/status`, `GET/POST /api/telegram/link`, `POST + DELETE /api/subscriptions`, `GET /admin/dlq` |
| `memeservice` (8080) | `services/memeservice.js` | `GET /api/v1/memes`, `/search`, `/{id}`, `/{id}/detail`, `/{id}/analytics`, `/{id}/virality`, `/{id}/image`, `GET /api/memes/{ticker}`, `/api/memes/batch`, `GET /api/news`; `POST /api/v1/memes/{id}/reactions` и `POST /api/memes/{ticker}/reactions` |
| `crowd-simulator` (8090) | `services/crowd-simulator.js` | `GET /actuator/health`, `GET /actuator/prometheus`, `GET /admin/state`, `POST /admin/viral/{ticker}`, опционально `POST /admin/config` |
| `hype-news` (8092) | `services/hype-news.js` | `GET /news` (первая страница, cursor-пагинация, `limit=50`), `POST /admin/news`, опционально `POST /admin/config`, `GET /actuator/health` |
| `meme-source` (8082) | `services/meme-source.js` | `GET /health`, `GET /status`; опционально `POST /sync?source=telegram|reddit` |
| `graphql-bff` (8085) | `services/graphql-bff.js` | `POST /graphql` — запросы к exchange, market-data, meme-service/news и две mutation реакций с `X-Internal-Token` |
| `web-ui` / nginx (5173) | `services/web-ui.js` | `GET /` и все проксируемые nginx маршруты: `/api/v1/memes`, `/api/quotes|hype|analytics|leaderboard`, `/graphql`, `/api/instruments|portfolio|orderbook`, `/api/subscriptions|telegram`, `/admin/dlq`, `/internal/reconcile/portfolios` |

### Что сознательно не включено в нагрузку по умолчанию

- **SSE `/api/quotes/stream`** (`market-data-service`) — долгоживущий поток, а не
  request/response; k6 не имеет первоклассного SSE-клиента и такое соединение
  нельзя корректно мерить через `http_req_failed`/RPS. Его стоит проверять
  отдельным smoke/chaos-инструментом.
- **`POST /api/auth/register|login|confirm|resend-verification`** — bcrypt,
  почта и одноразовые токены; не предназначены для RPS-нагрузки. Игроки для
  тестов создаются через `POST /admin/players` (быстро, без bcrypt/почты).
- **WebSocket** exchange-service — не входит в HTTP RPS сценарий.
- **Мутации, меняющие состояние системы**: `POST /api/me/api-key/rotate`,
  `POST /admin/players/{id}/rotate-key`, `POST /admin/leaderboard/reconcile`,
  `POST /admin/digest/run`, `POST /admin/dlq/replay`,
  `POST /admin/dlq/{notificationId}/replay`, `POST /admin/sync/news`,
  `POST /admin/sync/starter`, `POST /admin/memes/{id}/delist`,
  `DELETE /api/v1/memes/{id}`, `POST /api/v1/memes/ingest`. Они не должны
  случайно выполняться под нагрузкой.
- **`meme-source POST /sync`** — по умолчанию выключен (`SYNC_PCT=0`), потому
  что дергает внешние Telegram/Reddit и может ждать сетевой таймаут до 15 с.
- **`market-maker` не имеет бизнес-HTTP API** — только actuator. Подробности
  интерпретации max RPS ниже.

## Требования и подготовка стенда

1. Установлен k6 (проверено на `k6 v2.4.0`):
   ```bash
   k6 version
   ```
2. Поднят стек из `deploy/docker-compose.yml` (сервисы должны быть запущены и
   healthy). Базовые URL в тестах по умолчанию соответствуют
   `deploy/.env.example`: exchange `http://localhost:8081`, market-data `8083`,
   notification `8084`, memeservice `8080`, crowd `8090`, hype-news `8092`,
   meme-source `8082`, graphql-bff `8085`, market-maker `8093`, web-ui `5173`.
3. Значения `ADMIN_TOKEN`, `INTERNAL_TOKEN` по умолчанию совпадают с
   `deploy/.env.example`. Если стенд использует другие токены, передавайте их
   через `-e` (см. таблицу переменных).

Скрипты не требуют npm-сборки: используются только встроенные модули k6.
Все 16 JS-файлов проверены `k6 inspect`.

### Подготовка тестовых данных (`setup`)

По умолчанию `PROVISION=true`:

- `exchange.js`, `exchange-rps.js`, `market-data.js`, `graphql-bff.js`,
  `web-ui.js` при необходимости создают инструменты через
  `POST /admin/instruments` (нужны `ADMIN_TOKEN` + `INTERNAL_TOKEN`: тест
  находит `MARKET_MAKER`-игрока через `/internal/reconcile/portfolios`);
- exchange-тесты создают пул BOT-игроков через `POST /admin/players`;
- `memeservice.js`, `graphql-bff.js`, `web-ui.js` при отсутствии мемов создают
  тестовые мемы через `POST /api/v1/memes` (нужен `INTERNAL_TOKEN`).

Чтобы отключить создание данных, запускайте с `-e PROVISION=false` и заранее
задайте `TICKERS=A,B`, `API_KEYS=lol_local_...` (или `PLAYER_API_KEY`), а для
memeservice убедитесь, что в каталоге есть мемы.

## Переменные окружения

### Общие

| Переменная | По умолчанию | Назначение |
|---|---|---|
| `EXCHANGE_URL` | `http://localhost:8081` | exchange-service |
| `MARKET_DATA_URL` | `http://localhost:8083` | market-data-service |
| `NOTIFICATION_URL` | `http://localhost:8084` | notification-service |
| `MEME_SERVICE_URL` | `http://localhost:8080` | memeservice |
| `CROWD_URL` | `http://localhost:8090` | crowd-simulator |
| `HYPE_NEWS_URL` | `http://localhost:8092` | hype-news |
| `MEME_SOURCE_URL` | `http://localhost:8082` | meme-source |
| `GRAPHQL_URL` | `http://localhost:8085/graphql` | GraphQL BFF (полный URL) |
| `MARKET_MAKER_URL` | `http://localhost:8093` | market-maker |
| `WEB_UI_URL` | `http://localhost:5173` | nginx / web-ui |
| `ADMIN_TOKEN` | значение из `.env.example` | `X-Admin-Token` |
| `INTERNAL_TOKEN` | значение из `.env.example` | `X-Internal-Token` |
| `MM_API_KEY` | значение из `.env.example` | зарезервировано под окружение market-maker; текущими сценариями не используется |
| `PROVISION` | `true` | разрешить setup-создание игроков/инструментов/мемов |
| `TEST_TICKER_PREFIX` | `LT` | префикс тестовых тикеров (`LT01...`) |
| `TICKERS` | нет | список существующих TRADING-тикеров через запятую; приоритетнее авто-поиска |
| `TICKER` | первый мем | тикер для `crowd-simulator.js` (viral) |
| `SUB_TICKER` | `LT01` | тикер для подписок notification теста (формат 3..8 символов) |
| `API_KEYS` | нет | готовый список API-ключей игроков через запятую |
| `PLAYER_API_KEY` | нет | один готовый API-ключ (используется, если `API_KEYS` пуст) |
| `PLAYER_POOL_SIZE` | `5` | сколько BOT-игроков создать в setup сервисных тестов |
| `RATE` | у каждого сервиса свой | целевой RPS (constant-arrival-rate) сервисного теста |
| `DURATION` | `30s` | длительность теста |
| `PRE_ALLOCATED_VUS` | авто | предвыделенные VU |
| `MAX_VUS` | авто | максимум VU |

### Параметры сервисных тестов

| Переменная | Скрипт | По умолчанию | Назначение |
|---|---|---|---|
| `WORKLOAD` | `exchange.js` | `mixed` | `mixed` (чтение + 10% place/cancel) или `read` |
| `RATE` | `exchange.js` | `30` | целевой RPS |
| `RATE` | `market-data.js` | `50` | целевой RPS |
| `MARKET_DATA_REQUIRE_KEY` | `market-data.js` | `false` | если на стенде `lolance.security.api-key.require=true`, создать BOT-ключи для заголовка `X-API-Key` |
| `RATE` | `market-maker.js` | `20` | целевой RPS actuator-запросов |
| `RATE` | `notification-service.js` | `20` | целевой RPS |
| `RATE` | `memeservice.js` | `30` | целевой RPS |
| `RATE` | `crowd-simulator.js` | `20` | целевой RPS |
| `CROWD_CONFIG_WRITE` | `crowd-simulator.js` | `false` | включить `POST /admin/config` (меняет глобальную конфигурацию симулятора!) |
| `RATE` | `hype-news.js` | `20` | целевой RPS |
| `HYPE_CONFIG_WRITE` | `hype-news.js` | `false` | включить `POST /admin/config` |
| `HYPE_LATENCY_MS` | `hype-news.js` | `0` | значение `latencyMs` для admin config |
| `RATE` | `meme-source.js` | `50` | целевой RPS |
| `SYNC_PCT` | `meme-source.js` | `0` | доля запросов `POST /sync` в процентах (0..100); включать осторожно |
| `SYNC_TIMEOUT` | `meme-source.js` | `20s` | таймаут HTTP-запроса `/sync` |
| `RATE` | `graphql-bff.js` | `30` | целевой RPS |
| `RATE` | `web-ui.js` | `30` | целевой RPS |

### Переменные сценариев max RPS

| Переменная | По умолчанию | Назначение |
|---|---|---|
| `RPS` | нет | фиксированный целевой RPS; если задан — constant-arrival-rate + SLO-пороги |
| `RPS_STAGES` | exchange: `50,100,200,400,600`; market-maker: `100,300,600,1000,1500` | ступени ramp-arrival-rate, если `RPS` не задан |
| `RAMP_DURATION` | `15s` | длительность линейного подъёма к ступени |
| `HOLD_DURATION` | `20s` | удержание ступени |
| `DURATION` | `30s` | длительность fixed-режима (`RPS` задан) |
| `WORKLOAD` | `mixed` | exchange: `mixed` или `read` |
| `PER_KEY_RPS` | `6` | exchange: сколько RPS планировать на один BOT-ключ (лимит игрока 10 rps, берём запас) |
| `PLAYER_POOL_SIZE` | авто | exchange: размер пула ключей; авто = `ceil(maxTarget / PER_KEY_RPS)` |
| `ENDPOINT` | `mixed` | market-maker: `mixed`, `health` или `prometheus` |
| `SLO_P95_MS` | exchange: `1000`; market-maker: `500` | порог p95 в fixed-режиме |
| `SLO_ERROR_RATE_PCT` | `1` | допустимый процент ошибок в fixed-режиме |
| `SLO_MAX_429` | `0` | exchange: максимум HTTP 429 в fixed-режиме |
| `SUMMARY_JSON` | нет | путь, куда дополнительно сохранить полный JSON-отчёт k6 |

## Запуск сервисных тестов

Из корня репозитория:

```bash
# exchange-service
k6 run -e RATE=30 -e DURATION=1m load-tests/services/exchange.js

# market-data-service
k6 run -e RATE=50 -e DURATION=1m load-tests/services/market-data.js

# market-maker (actuator)
k6 run -e RATE=20 -e DURATION=1m load-tests/services/market-maker.js

# notification-service
k6 run -e RATE=20 -e DURATION=1m load-tests/services/notification-service.js

# memeservice
k6 run -e RATE=30 -e DURATION=1m load-tests/services/memeservice.js

# crowd-simulator
k6 run -e RATE=20 -e DURATION=1m load-tests/services/crowd-simulator.js

# hype-news
k6 run -e RATE=20 -e DURATION=1m load-tests/services/hype-news.js

# meme-source (только health/status)
k6 run -e RATE=50 -e DURATION=1m load-tests/services/meme-source.js

# graphql-bff
k6 run -e RATE=30 -e DURATION=1m load-tests/services/graphql-bff.js

# web-ui / nginx
k6 run -e RATE=30 -e DURATION=1m load-tests/services/web-ui.js
```

Пример с переопределением токенов и URL:

```bash
k6 run \
  -e EXCHANGE_URL=http://localhost:8081 \
  -e ADMIN_TOKEN=my-admin-token \
  -e INTERNAL_TOKEN=my-internal-token \
  -e RATE=40 -e DURATION=2m \
  load-tests/services/exchange.js
```

Важные замечания по отдельным сервисам:

- **exchange-service** ограничивает каждого игрока 10 rps (50 rps для
  `MARKET_MAKER`), а анонимные запросы — 10 rps на IP. Поэтому все запросы
  exchange-теста идут с `X-API-Key` из пула; сервисный тест на `RATE=30`
  использует пул из 5 ключей, что даёт запас. При `RATE > 50` увеличьте
  `PLAYER_POOL_SIZE` или передайте `API_KEYS` (иначе возможны 429 — это
  ожидаемое поведение rate limiter, но вырастет `http_429_total`).
- **notification-service** при первом обращении с новым `X-API-Key` сам
  introspect-ит ключ через exchange (`/api/me`, кэш 60 с). `setup` прогревает
  кэш для всех ключей пула, чтобы старт нагрузки не создавал лишний всплеск к
  exchange. `POST /api/subscriptions` создаёт уникальную подписку и сразу её
  удаляет, чтобы не упереться в лимит 100 активных подписок.
- **memeservice**: mutation-запросы реакций отправляются с `X-Internal-Token`
  (`meme.reactions.require-token=true` по умолчанию). `GET /{id}/image` может
  вернуть 404, если у мема нет изображения — это допустимый ответ и он не
  считается ошибкой. `search` использует фиксированный запрос `q=mem`.
- **hype-news**: `POST /admin/news` добавляет записи в ленту (по умолчанию
  небольшой вес ~15% запросов). Для чистого чтения без записи можно временно
  поднять вес чтения или снизить `RATE`.
- **crowd-simulator**: `POST /admin/viral/{ticker}` может вернуть 404, если
  тикер ещё не попал в `MemeRegistry` (он наполняется событиями Kafka) — это
  допустимый ответ. Проверка принимает 202 и 404. Запись конфига выключена по
  умолчанию, так как меняет глобальное состояние симулятора.
- **meme-source**: `/sync` по умолчанию не вызывается. Для отдельной проверки
  добавьте `-e SYNC_PCT=5` (нагрузка пойдёт во внешние Telegram/Reddit, возможны
  таймауты и рост длительности запросов).

## Определение максимального RPS

### exchange-service

Сценарий: `load-tests/scenarios/exchange-rps.js`.

Два режима:

1. **Sweep** (по умолчанию) — `ramping-arrival-rate` проходит ступени
   `RPS_STAGES`, на каждой держит `HOLD_DURATION`. В конце печатается сводка:
   фактический RPS (`http_reqs` rate), p95/p99, ошибки, `checks`, число 429 и
   `dropped_iterations`. В этом режиме пороги не валят запуск — вы смотрите,
   на какой ступени начинают расти задержки/ошибки/дропы.

   ```bash
   k6 run load-tests/scenarios/exchange-rps.js
   ```

   Пример с более широкой сеткой и только чтением:

   ```bash
   k6 run \
     -e RPS_STAGES=100,250,500,750,1000 \
     -e RAMP_DURATION=15s -e HOLD_DURATION=30s \
     -e WORKLOAD=read \
     load-tests/scenarios/exchange-rps.js
   ```

2. **Fixed target** (подтверждение границы / pass-fail) — задайте `RPS` и
   `DURATION`; включаются пороги:
   - `http_req_failed < SLO_ERROR_RATE_PCT` (по умолчанию 1%);
   - `checks > 0.99`;
   - `http_req_duration p(95) < SLO_P95_MS` (по умолчанию 1000 мс);
   - `http_429_total <= SLO_MAX_429` (по умолчанию 0);
   - `dropped_iterations == 0`.

   ```bash
   k6 run -e RPS=400 -e DURATION=1m load-tests/scenarios/exchange-rps.js
   k6 run -e RPS=400 -e DURATION=1m -e WORKLOAD=read load-tests/scenarios/exchange-rps.js
   ```

   Методика: найдите максимальную ступень из sweep, которая выглядит
   устойчивой, затем проверьте её и соседние значения в fixed-режиме. Если
   `http_429_total` растёт, но ошибок/долгих ответов нет — это не предел
   exchange, а нехватка ключей пула: увеличьте `PLAYER_POOL_SIZE` (или
   уменьшите `PER_KEY_RPS`), либо передайте готовые `API_KEYS`. Если же при
   отсутствии 429 растут `p95`, `http_req_failed` или `dropped_iterations` —
   это предел стенда.

Особенности расчёта ключей: авто-пул = `ceil(maxTarget / PER_KEY_RPS)` BOT-игроков;
каждый игрок ограничен 10 rps, `PER_KEY_RPS=6` даёт запас. Например, для
`RPS_STAGES=...,1000` будет создано ~167 игроков. Создание игроков идёт через
`POST /admin/players` и может занять заметное время на setup; для повторных
прогонов удобно один раз создать ключи и передавать их в `API_KEYS`.

Полезно запускать с `-e SUMMARY_JSON=exchange-rps.json` и сохранять
`--out json=raw.json` для разбора по тегам `operation`.

### market-maker

Сценарий: `load-tests/scenarios/market-maker-rps.js`.

Ключевая особенность: **у market-maker нет бизнес-HTTP API** — он сам является
клиентом exchange и market-data и работает по расписанию (`@Scheduled
fixedDelay = mm.refresh-ms`, по умолчанию 5000 мс), ограничивая исходящие
запросы в exchange через `RequestPacer` (`mm.max-requests-per-second`, по
умолчанию 40; exchange разрешает `MARKET_MAKER` до 50 rps). Входящий HTTP —
только Spring Boot Actuator (`/actuator/health`, `/health/liveness`,
`/health/readiness`, `/actuator/info`, `/actuator/prometheus`).

Сценарий измеряет максимальный входящий RPS actuator-слоя market-maker:

- sweep по `RPS_STAGES` (по умолчанию `100,300,600,1000,1500`) или fixed
  `RPS` с порогами `p95 < SLO_P95_MS` (500 мс по умолчанию), ошибки < 1%,
  `dropped_iterations == 0`;
- `ENDPOINT=mixed` (по умолчанию, 50/50 health/prometheus), `health` или
  `prometheus`;
- `setup` и `teardown` снимают `/actuator/prometheus` и выводят в лог
  прирост `mm_orders_placed_total` и `mm_cycle_finished_total` за время теста
  (в запросах/секунду и циклах/секунду) — это показывает, сколько реальной
  котировочной активности совершил фоновый market-maker, пока шёл обстрел
  actuator.

```bash
# Sweep входящего actuator RPS
k6 run load-tests/scenarios/market-maker-rps.js

# Подтверждение предела с порогами
k6 run -e RPS=800 -e DURATION=1m -e ENDPOINT=mixed load-tests/scenarios/market-maker-rps.js

# Только health или только prometheus
k6 run -e RPS=1000 -e DURATION=1m -e ENDPOINT=health load-tests/scenarios/market-maker-rps.js
k6 run -e RPS=500 -e DURATION=1m -e ENDPOINT=prometheus load-tests/scenarios/market-maker-rps.js
```

Как трактовать результат:

- **Максимальный входящий HTTP RPS market-maker** — это граница actuator на
  данном стенде (обычно упирается в Tomcat/JVM/сбор метрик Prometheus).
- **Пропускная способность котировочного цикла** измеряется не входящим k6, а
  фоновыми счётчиками `mm_orders_placed_total` / `mm_cycle_finished_total`
  (их дельты выводятся в `teardown`). Она ограничена настройками контейнера
  `MM_MAX_REQUESTS_PER_SECOND` (40) и `MM_REFRESH_MS` (5000). Чтобы проверить
  другой режим, измените эти env-переменные в `deploy/docker-compose.yml` /
  `.env`, перезапустите market-maker и сравните дельты метрик. Если при
  высоком входящем RPS actuator фоновые дельты падают или появляются ошибки
  `mm_quote_failures_total`, значит нагрузка на actuator конкурирует с
  котировочным циклом.

## Чтение результатов

- `checks` / `http_req_failed` — корректность ответов. В сервисных тестах
  порог `checks > 0.99`, `http_req_failed < 1%`, `p95 < 1s`, `p99 < 2s`
  (для market-maker/market-data пороги p95 жёстче — см. скрипты).
- `http_reqs` rate — фактический достигнутый RPS (для mixed-нагрузки exchange
  одна итерация place/cancel делает 2 HTTP-запроса, поэтому смотрите именно
  `http_reqs`, а не только число итераций).
- `dropped_iterations > 0` — k6 не смог отправить запросы с заданной
  интенсивностью (исчерпаны VU или таймауты); для вывода о максимальном RPS
  это сигнал деградации.
- `http_429_total` — срабатывания rate limiter exchange. Это не обязательно
  деградация сервиса, но для заявленного RPS нужно либо достаточно ключей
  пула, либо понимание, что тест упирается в лимит.
- Для коррелирования с инфраструктурой используйте Prometheus/Grafana стенда
  (если подняты): `exchange_match_duration_seconds`, `http_server_requests`,
  `mm_orders_placed_total`, `mm_cycle_finished_total`,
  `mm_quote_failures_total`, а также метрики Redis/Postgres/Kafka.

## Структура

```text
load-tests/
├── README.md
├── lib/
│   ├── config.js            # URL/токены/общие env и хелперы профилей нагрузки
│   ├── common.js            # HTTP/auth, setup-хелперы, взвешенный выбор, пул ключей
│   ├── exchange-workload.js # общий профиль запросов exchange
│   └── prometheus.js        # разбор mm_* счётчиков из /actuator/prometheus
├── services/                # по одному сценарию на сервис
└── scenarios/
    ├── exchange-rps.js      # sweep/fixed max RPS для exchange
    └── market-maker-rps.js  # sweep/fixed actuator RPS + дельты фоновых метрик MM
```
