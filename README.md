# LOLance

Биржа мемов (выпускной проект Java-курса). Торгуем мемами как акциями за виртуальную валюту HYP.

- Спецификация: [`docs/LOLance-spec.md`](docs/LOLance-spec.md)
- Исходное ТЗ: [`docs/MemeX-TZ.pdf`](docs/MemeX-TZ.pdf)

## Структура

```
contracts/          # общие контракты: Kafka events, OpenAPI, GraphQL schema, fixtures, stubs
libs/               # shared libraries (security-starter)
services/           # микросервисы
  exchange-service/
  meme-service/
  market-data-service/
  notification-service/
  graphql-bff/
  market-maker/
  crowd-simulator/
  meme-source/
  hype-news/
  web-ui/
bot-starter/        # Bot.java (один файл, java Bot.java)
load-tests/         # Gatling
deploy/             # docker-compose, infra configs, grafana
docs/               # spec, ADR, postmortems
scripts/            # helper/chaos scripts
feature/            # ветки/работа по фичам (папка для организации)
fix/                # ветки/работа по фиксам (папка для организации)
```

## Ветки и PR

- `main` — стабильная ветка, **прямые пуши запрещены**, только PR из `dev`.
- `dev` — интеграционная ветка, **прямые пуши запрещены**, только PR из `feature/*` и `fix/*`.
- Рабочие ветки: `feature/<service>-<short-name>`, `fix/<service>-<short-name>`.

## Быстрый старт (M0 skeleton)

```bash
# инфраструктура (когда будет готов deploy/docker-compose.infra.yml)
docker compose -f deploy/docker-compose.infra.yml up -d

# весь стенд (цель)
docker compose -f deploy/docker-compose.yml up -d
```

## Стек

- Java 25, Spring Boot 4.x, Gradle (Kotlin DSL)
- Kafka, PostgreSQL, MongoDB, Redis, ClickHouse, RabbitMQ, Elasticsearch
- OpenTelemetry, Prometheus, Grafana, Loki, Tempo
- React + TypeScript + Vite (web-ui)
