# Тестирование `notification-service`

Набор нагрузочных, E2E-, стресс- и chaos-тестов для `notification-service` с live-дашбордами и доставкой реальных уведомлений в Telegram-бот.

```mermaid
flowchart LR
    P1["Фаза 1: k6 Load & E2E<br/>(API CRUD, Security, Telegram E2E)"]
    P2["Фаза 2: Chaos-Day<br/>(Dedup, DLT, DLQ, 429/5xx, Рестарты)"]
    P3["Фаза 3: Kafka Stress<br/>(150 evt/s × 20s → Bucket4j)"]
    P1 --> P2 --> P3
```

---

## Быстрый старт

Из корня репозитория (PowerShell):

```powershell
# 1. Поднять/обновить окружение для нагрузочных тестов
docker compose -f deploy/docker-compose.yml -f deploy/docker-compose.loadtest.yml up -d prometheus telegram-proxy notification

# 2. Запустить все 3 фазы (подставьте ваш ключ БЕЗ угловых скобок)
powershell -ExecutionPolicy Bypass -File .\load-tests\notification\run-k6.ps1 `
  -Mode full `
  -Profile load `
  -ApiKey "ВАШ_API_KEY" `
  -IncludeDisruptive `
  -IncludeKafkaStress `
  -VerifyAlerts `
  -Cleanup `
  -OpenDashboard
```

> **Важно:** передавайте значение ключа без символов `<` и `>`, иначе `X-API-Key` не пройдёт аутентификацию (`401`). Если ключ часто ротируется, удобнее использовать `-Email` и `-Password` — скрипт сам получит свежий JWT.

Что делает команда:
1. Поднимает `prometheus` (с RemoteWrite для `k6`), `telegram-proxy` (WireMock) и `notification`.
2. Открывает дашборды в браузере.
3. Последовательно прогоняет все 3 фазы и подчищает тестовые подписки.

---

## Дашборды

| Инструмент | URL | Что смотреть |
| --- | --- | --- |
| **k6 Web Dashboard** | `http://127.0.0.1:5665` | Live RPS, latency, VU, checks (во время фазы 1) |
| **Grafana** | `http://localhost:3000/d/lolance-notification?refresh=5s` | Метрики `notification-service`, Kafka, RabbitMQ, Bucket4j |
| **Grafana Tempo** | `http://localhost:3000/explore` | Сквозные OpenTelemetry-трейсы между сервисами |
| **RabbitMQ UI** | `http://localhost:15672` | Очереди, retry, delay, DLQ |

---

## Сценарии тестирования

### Фаза 1 — Нагрузка, безопасность и E2E (`k6/notification-load.js`)

| Сценарий | Назначение | Ключевые параметры / проверки |
| --- | --- | --- |
| `api_subscriptions_crud` | CRUD-нагрузка на API | `POST/GET/DELETE /api/subscriptions`, `/api/telegram/status`, `/actuator/health`; 25 изолированных игроков, проверка кэша `X-API-Key` |
| `security_and_contracts` | Контракты и безопасность | `401` без ключа / с невалидным ключом, `401/403` на `/admin/dlq` для игрока, `400` при ошибке валидации, `404` IDOR на удаление чужой подписки |
| `telegram_live_pipeline` | Живой E2E в Telegram | Все 5 типов подписок (`MY_TRADES`, `PRICE_BELOW`, `PRICE_ABOVE`, `NEWS`, `DAILY_DIGEST`) с W3C `traceparent` + burst для проверки `Bucket4j` |
| `metrics_live_poller` | Стриминг метрик | Опрос `/actuator/prometheus` каждые 2 с, отправка в Prometheus RemoteWrite |

**Пороги (`thresholds`):**

| Метрика | Порог |
| --- | --- |
| `http_req_duration{scenario:api_subscriptions_crud}` | `p(95) < 300ms`, `p(99) < 500ms` |
| `http_req_failed{scenario:api_subscriptions_crud}` | `< 1%` |
| `notif_api_success` | `> 99%` |
| `notif_security_checks_ok` | `100%` |
| `svc_dlq_size` / `svc_cb_open` | `== 0` |

**Профили `-Profile`:**

| Профиль | Длительность | Пик VU |
| --- | --- | ---: |
| `smoke` | 45 с | 5 |
| `load` *(default)* | 2 мин | 25 |
| `stress` | 3 мин | 80 |
| `soak` | 5 мин | 20 |

---

### Фаза 2 — Chaos-Day и наблюдаемость (`chaos-notification.ps1`)

#### Очереди, дедупликация и DLQ

| Сценарий | Что делаем | Ожидаемый результат |
| --- | --- | --- |
| `rabbit-dedup` | 10 идентичных `SendNotification` в `notify.exchange` | `notification_dedup_skipped_total >= 9`, в Telegram **1** сообщение |
| `kafka-dedup` | 3 одинаковых `TradeExecuted` в топик `trades` | `daily_stats.trades_count` `+1`, в Telegram **1** `MY_TRADE` |
| `kafka-poison` + `alert-kafka-dlt` | Битый JSON в топик `trades` | Уходит в `trades.DLT`, новые сделки доставляются, алерт `NotificationKafkaDltMessages` → `firing` |
| `delayed-digest` | Сообщение в `notify.digest.delay` (`expiration=5000`) | Доставляется через DLX после истечения TTL |
| `dlq-replay` + `alert-dlq-not-empty` | Сообщение с `x-attempt=5` в `notify.dlq` | Видно в `GET /admin/dlq`, алерт `NotificationDlqNotEmpty`, после `POST /admin/dlq/replay` — доставлено |

#### Сбои Telegram и зависимостей

| Сценарий | Что делаем | Ожидаемый результат |
| --- | --- | --- |
| `tg-429-retry` | Инъекция `429 retry_after=3` в `telegram-proxy` | Уход в retry-очередь RabbitMQ и последующая доставка |
| `tg-5xx-cb-open` + `alert-cb-open` | Серия `500` от `telegram-proxy` | Открытие `CircuitBreaker`, алерт `NotificationTelegramCircuitBreakerOpen`, затем восстановление |
| `exchange-down` | Остановка `exchange` | Caffeine-кэш (60 с, `200` для известного ключа), `503` для нового, retry дайджеста и доставка после старта |
| `market-data-down` | Остановка `market-data-service` | Дайджест доставляется без блока `top-movers` (graceful degradation) |
| `notification-restart` | Зависший `SENDING` lock (`>60s`) + рестарт `notification` | Восстановление доставки без DLQ и дублей |
| `rabbit-restart` | Рестарт контейнера `rabbitmq` | Восстановление подключения и успешная отправка дайджеста |

#### Трассировка и безопасность

| Сценарий | Что проверяем |
| --- | --- |
| `tempo-trace` | В Tempo (`:3200/api/traces/<traceId>`) сквозной OpenTelemetry-трейс содержит спаны между сервисами |
| `secret-audit` | В логах `notification` нет `TELEGRAM_BOT_TOKEN`, `API_KEY`, `ADMIN_TOKEN` и немаскированного `chat_id` |

---

### Фаза 3 — Стресс Kafka → RabbitMQ → Bucket4j (`kafka-stress.ps1`)

| Параметр | Значение |
| --- | --- |
| Поток | **150 `TradeExecuted`/сек × 20 с** (`3 000` событий) |
| Виртуальные чаты | **60** (`-900001..-900060`, перехватываются `telegram-proxy`) |
| Проверки | Нет lag'а Kafka, стабильный HikariCP, лимитер `Bucket4j` (`30 msg/sec`), `DLQ = 0`, `Kafka DLT = 0` |
| Очистка | Синтетические записи автоматически удаляются из Postgres |

---

## Полезные флаги `run-k6.ps1`

| Флаг | По умолчанию | Описание |
| --- | --- | --- |
| `-Mode` | `load` | `load`, `chaos`, `kafka-stress` или `full` (все 3 фазы) |
| `-Profile` | `load` | `smoke`, `load`, `stress`, `soak` |
| `-ApiKey` | `$env:LOLANCE_API_KEY` | API-ключ игрока с привязанным Telegram (без `<...>`) |
| `-Email` / `-Password` | env | Альтернатива `-ApiKey`: автологин с получением JWT |
| `-IncludeDisruptive` | `false` | Включить остановки/рестарты контейнеров в фазе 2 |
| `-IncludeKafkaStress` | `false` | Добавить фазу 3 при `-Mode full` |
| `-VerifyAlerts` | `false` | Проверять переход Prometheus-алертов в `firing` |
| `-Cleanup` | `false` | Удалить подписки одноразовых load-игроков |
| `-OpenDashboard` | `false` | Открыть Grafana, RabbitMQ и Tempo в браузере |
| `-OpenK6Dashboard` | `false` | Автоматически открыть live-отчёт `k6` (`:5665`) |

---

## Отчёты

Сохраняются в `load-tests/notification/reports/`:
- `k6-<timestamp>.html` — интерактивный HTML-отчёт `k6`;
- `k6-<timestamp>.json` — сырые метрики, проверки и `thresholds`.

---

## Частые проблемы

| Симптом | Причина и решение |
| --- | --- |
| `502 Bad Gateway` в браузере на `/api/telegram/*` или `/api/subscriptions` | После пересоздания `notification` Nginx в `deploy-web-ui-1` держит старый IP. Выполните `docker restart deploy-web-ui-1`. |
| `ERRO [...] User account is NOT linked to Telegram` при привязанном боте | `k6` получил не-`200` (обычно `401` из-за отозванного ключа или лишних скобок `<...>` вокруг `-ApiKey`). Проверьте актуальный ключ или используйте `-Email`/`-Password`. |
