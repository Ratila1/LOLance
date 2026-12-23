# LOLance

Биржа мемов (выпускной проект Java-курса). Торгуем мемами как акциями за виртуальную валюту HYP.

- Спецификация: [`docs/LOLance-spec.md`](docs/LOLance-spec.md)
- Архитектурный обзор: [`docs/architecture-review.md`](docs/architecture-review.md)
- Исходное ТЗ: [`docs/MemeX-TZ.pdf`](docs/MemeX-TZ.pdf)

## Структура

```
contracts/          # общие контракты: Kafka events, OpenAPI, GraphQL schema, fixtures, stubs
libs/               # shared libraries (security-starter)
services/           # микросервисы
  exchange-service/
  memeservice/
  market-data-service/
  notification-service/
  graphql-bff/
  market-maker/
  crowd-simulator/
  meme-source/
  meme-starter/
  hype-news/
  web-ui/
load-tests/         # k6 / нагрузочные тесты
deploy/             # docker-compose, infra configs, grafana
docs/               # spec, ADR, postmortems, architecture-review
scripts/            # helper/chaos scripts
feature/            # ветки/работа по фичам (папка для организации)
fix/                # ветки/работа по фиксам (папка для организации)
```

## CI

Все Gradle-джобы в `.github/workflows/` запускаются через [`.github/gradle-retry.sh`](.github/gradle-retry.sh), который:
- подключает init-скрипт [`.github/maven-central-mirror.init.gradle`](.github/maven-central-mirror.init.gradle) с зеркалом Google Maven Central (с фолбэком на `mavenCentral()`), чтобы не ловить `HTTP 429` от `repo.maven.apache.org` при параллельном запуске с холодным кэшем;
- при транзиентных `HTTP 429` делает ретраи с экспоненциальным backoff и jitter.

## Ветки и PR

- `main` — стабильная ветка, **прямые пуши запрещены**, только PR из `dev`.
- `dev` — интеграционная ветка, **прямые пуши запрещены**, только PR из `feature/*` и `fix/*`.
- Рабочие ветки: `feature/<service>-<short-name>`, `fix/<service>-<short-name>`.

## Быстрый старт

Команды выполняются из каталога `deploy`. [Настройки и карта портов](deploy/README.md).

```powershell
if (!(Test-Path .env)) { Copy-Item .env.example .env }
docker compose up -d --build --wait --wait-timeout 240
```

## Стек

- Java 25, Spring Boot 4.x, Gradle (Kotlin DSL)
- Kafka, PostgreSQL, MongoDB, Redis, ClickHouse, RabbitMQ, Elasticsearch
- OpenTelemetry, Prometheus, Grafana, Loki, Tempo
- React + TypeScript + Vite (web-ui)
