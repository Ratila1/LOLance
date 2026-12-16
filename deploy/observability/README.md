# Наблюдаемость (локальный стенд)

Prometheus + Grafana + OpenTelemetry Collector + Tempo для exchange-service:
метрики, дашборд, алерты, трейсы. Docker Compose-файл:
`deploy/docker-compose.observability.yml`.

## Запуск

```bash
# только инфра + наблюдаемость (сервис exchange уже должен быть в той же сети)
docker compose -f deploy/docker-compose.infra.yml \
               -f deploy/docker-compose.observability.yml up -d

# полный стенд + наблюдаемость
docker compose -f deploy/docker-compose.yml \
               -f deploy/docker-compose.observability.yml up -d
```

Оба compose-файла должны подниматься в одном проекте (по умолчанию —
`deploy`, имя берётся из каталога первого файла). Тогда Prometheus видит
сервисы по DNS-именам `exchange:8081` и `market-maker:8093` (спека §5.2).

| Что | Адрес |
|---|---|
| Prometheus | http://localhost:9090 |
| Prometheus targets | http://localhost:9090/targets |
| Grafana | http://localhost:3000 (`admin` / `admin`, переопределяется `GRAFANA_ADMIN_USER` / `GRAFANA_ADMIN_PASSWORD`) |
| Дашборд | http://localhost:3000/d/exchange-service |
| Tempo (API/UI) | http://localhost:3200 |
| OTLP gRPC | `localhost:4317` |
| OTLP HTTP | `localhost:4318` |
| OTLP-метрики (экспортер коллектора) | http://localhost:8889/metrics |

## Состав каталога

```
deploy/
  docker-compose.observability.yml          # prometheus, grafana, otel-collector, tempo
  observability/
    README.md                               # этот файл
    prometheus/prometheus.yml               # scrape: exchange:8081, market-maker:8093, сам prometheus
    prometheus/alerts.yml                   # ExchangeOutboxBacklog, ExchangeMatchP99High, ...
    grafana/provisioning/datasources/datasources.yml   # Prometheus (default), Tempo, Loki
    grafana/provisioning/dashboards/dashboards.yml     # file provider -> /var/lib/grafana/dashboards
    grafana/provisioning/alerting/alerts.yml           # правила + контакт (webhook-заглушка)
    grafana/dashboards/exchange.json        # дашборд "LOLance Exchange" (uid exchange-service)
    otel-collector/config.yaml              # OTLP 4317/4318 -> Tempo, prometheus exporter :8889
    tempo/tempo.yaml                        # single-binary, local storage
```

## Дашборд «LOLance Exchange»

`schemaVersion: 39`, `uid: exchange-service`, теги `lolance, exchange, chaos,
prometheus`. Панели:

* заявки в секунду по типу/стороне/результату (`exchange_orders_total`);
* сделки в секунду (из `exchange_orders_total{result=~FILLED|PARTIALLY_FILLED}`);
* длительность матчинга p50/p95/p99 (`exchange_match_duration_seconds`, порог 0.5 с);
* 4xx/5xx (`http_server_requests_seconds_count`);
* outbox pending и publish lag (`exchange_outbox_pending`, `exchange_outbox_publish_lag_seconds`);
* rate limited + недоступность Redis (`exchange_rate_limited_total`, `exchange_rate_limit_redis_unavailable_total`);
* ошибки аутентификации (`security_auth_failures_total`);
* глубина стакана (`exchange_orderbook_depth`, переменная `TICKER`);
* JVM heap.

Переменные: `${DS_PROMETHEUS}` (datasource, по умолчанию Prometheus) и
`$TICKER` (мульти-выбор, `All` по умолчанию).

Панели по HTTP и JVM фильтруют `job="exchange"` — это соответствует
`prometheus/prometheus.yml`. Если переименуете job, поправьте эти запросы
(иначе панели будут пустыми).

Импорт на другой стенд: Grafana → Dashboards → New → Import → загрузить
`exchange.json` → выбрать Prometheus datasource.

## Алерты

Дублируются в двух местах, чтобы условия срабатывали и в Prometheus, и в
Grafana (удобно, когда единственный UI — Grafana):

| Алерт | Условие | `for` |
|---|---|---|
| `ExchangeOutboxBacklog` | `exchange_outbox_pending > 100` | 5m |
| `ExchangeMatchP99High` | `histogram_quantile(0.99, sum by (le) (rate(exchange_match_duration_seconds_bucket[5m]))) > 0.5` | 5m |

В `prometheus/alerts.yml` дополнительно есть `ExchangeOutboxPublishStalled`
(лаг публикации > 60 с) — метрика появится после TODO п. 2.1.

Контакт в Grafana (`grafana/provisioning/alerting/alerts.yml`) — заглушка:
webhook на `http://localhost:5001/lolance-alerts`. Замените URL на реальный
приёмник (Slack/Telegram/шлюз) или отключите политику уведомлений.

Проверка вручную:

```bash
# правила загружены?
curl -s http://localhost:9090/api/v1/rules | grep Exchange
# состояние алертов в Grafana
curl -s http://localhost:3000/api/prometheus/grafana/api/v1/rules | head
```

Сценарии, на которых алерты должны срабатывать, — `scripts/chaos/`:
`kafka-down.sh` (outbox backlog) и `flood-1000rps.sh` (p99 матчинга).

## Трейсы (OTel + Tempo)

Коллектор принимает OTLP на 4317/4318 и отправляет трейсы в Tempo по
`tempo:4317` (внутри compose-сети), плюс печатает debug-вывод. Метрики,
пришедшие по OTLP, отдаются на `:8889/prometheus`.

Чтобы exchange отправлял трейсы (TODO п. 2.3), в его окружении нужен адрес
коллектора. Варианты:

```yaml
# Spring Boot OTLP export (micrometer-tracing-bridge-otel уже в зависимостях)
MANAGEMENT_OTLP_TRACING_ENDPOINT: http://otel-collector:4318/v1/traces

# либо OTel Java agent
OTEL_EXPORTER_OTLP_ENDPOINT: http://otel-collector:4317
OTEL_SERVICE_NAME: exchange-service
```

Проверка: `curl -s http://localhost:3200/api/search/tags` и поиск трейса в
Grafana (Explore → Tempo) по `service.name=exchange-service`.

## Loki

Datasource Loki провижинится на `http://loki:3100`, но сам Loki в этот
compose-файл не входит (в спеке §5.1 он есть в инфраструктуре). Пока Loki не
поднят в той же сети, datasource будет отдавать ошибку — это ожидаемо и на
метрики/трейсы не влияет.

## Данные и ретеншн

* Prometheus — 7 дней (`--storage.tsdb.retention.time=7d`), volume `prometheus-data`;
* Tempo — 24 часа (`compactor.compaction.block_retention`), volume `tempo-data`;
* Grafana — volume `grafana-data` (админ, состояние UI).

Сброс: `docker compose -f deploy/docker-compose.observability.yml down -v`
(удалит и volumes — история метрик/трейсов пропадёт).

## Проверка конфигов

```bash
# YAML/JSON
pwsh -c "Get-Content deploy/observability/grafana/dashboards/exchange.json | ConvertFrom-Json | Out-Null"
docker compose -f deploy/docker-compose.observability.yml config > $null

# Prometheus: правила и конфиг
curl -s http://localhost:9090/-/ready
curl -s http://localhost:9090/api/v1/rules
```

## Диагностика

| Симптом | Что проверить |
|---|---|
| `exchange` target `DOWN` | сервис не запущен/не в той сети; `docker compose ps`, `curl localhost:8081/actuator/health` |
| Панели пустые, targets UP | не те имена job (`job="exchange"`), либо метрика ещё не реализована (TODO п. 2.1) |
| Нет метрик Kafka | `spring-kafka` метрики появляются при активности producer/consumer |
| Tempo пустой | exchange не отправляет OTLP (см. выше), либо коллектор не видит Tempo |
| Grafana не видит дашборд | путь `/var/lib/grafana/dashboards` смонтирован? `docker logs exchange-grafana` |
