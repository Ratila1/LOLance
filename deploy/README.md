# Локальный стенд LOLance

Из каталога `deploy` скопируйте `.env.example` в `.env`, если локального файла ещё нет. Настройте значения под свой стенд. Не добавляйте `.env` в Git.

```powershell
if (!(Test-Path .env)) { Copy-Item .env.example .env }
docker compose up -d --build --wait --wait-timeout 240
docker compose ps -a
```

Образы JVM собираются внутри Docker. Для первого запуска нужен доступ к реестрам образов и репозиториям зависимостей.

| Порт по умолчанию | Сервис |
|---:|---|
| 5173 | Web UI |
| 8080–8086 | Meme Service, Exchange, Meme Source, Market Data, Notification, GraphQL BFF, Debezium |
| 8090, 8092, 8093 | Crowd Simulator, Hype News, Market Maker |
| 5432–5436 | PostgreSQL для каталога, Exchange, стартовых мемов, новостей и уведомлений |
| 6379, 8123 | Redis и ClickHouse |
| 5672, 15672 | RabbitMQ и его веб-интерфейс |
| 1025, 8025 | SMTP и веб-интерфейс Mailpit |
| 9000, 9001 | API и консоль MinIO |
| 9092 | Kafka для клиентов на хосте |
| 3000, 3200, 9090 | Grafana, Tempo, Prometheus |
| 4317, 4318, 8889 | OTLP gRPC, OTLP HTTP и метрики коллектора |

Порты по умолчанию доступны только с локальной машины. Изменение порта хоста в `.env` не требует менять внутренние адреса Compose. Kafka внутри сети доступна на `kafka:29092`.

Notification по умолчанию пишет уведомления в лог. Для Telegram задайте имя и токен бота и переключите отправку и polling. Автоматический импорт Meme Source выключен по умолчанию. Чтобы включить его, задайте `MEME_SOURCE_ENABLE_SCHEDULER=true`.

Тикеры в локальном стенде состоят из 2–16 символов. Первый символ — буква A–Z или цифра. В остальных позициях также допустим дефис. Обновляйте Exchange, BFF, Market Data, Market Maker, Crowd и каталог вместе.

После обновления Market Data автоматически перечитает сохранённые события листинга и снятия с торгов отдельной группой Kafka `market-data-service-catalog-v2`. Позиции потребления сделок, реакций и игроков остаются в прежней группе. В каталоге Kafka должны сохраниться актуальные события по каждому тикеру. Если топик был очищен, восстановите его из актуального состояния каталога до проверки котировок. Старые реакции из `hype.DLT` автоматически не переигрываются.

Debezium (`debezium-connect`) автоматически настраивается сервисом `debezium-init` только для БД `memeservice` ([config.json](config.json), таблица `public.outbox_events`): коннектор использует `StringConverter` для ключей и значений и пробрасывает заголовки `event-id`, `event-type` и ключ партиционирования `event_key`. `debezium-init` повторяет регистрацию при ошибках и завершается с ошибкой, если коннектор не перешёл в состояние `RUNNING`; логи и статус можно посмотреть командой `docker compose logs debezium-init` и запросом `http://localhost:8086/connectors?expand=status`.

Exchange-service публикует исходящие события (`orders`, `trades`, `players`) самостоятельно через встроенный relay (`OutboxKafkaPublisher`): он забирает строки из таблицы `outbox` (`attempts`, `available_at`, lease), отправляет в Kafka с заголовками `event-id`, `event-type`, `outbox-id`, `schema-version`, `traceparent`, помечает успешные строки `published_at`, ретраит с backoff и после исчерпания попыток отправляет в `<topic>.DLT` и помечает строку `dead`. Ретеншен-очистка (`EXCHANGE_OUTBOX_RETENTION_HOURS`, по умолчанию 1 час) удаляет только терминальные строки (`published_at` или `dead_at` установлены); неопубликованные строки переживают длительную недоступность Kafka. Debezium для exchange больше не используется, чтобы не допустить двойной публикации. Метрики relay: `exchange_outbox_pending`, `exchange_outbox_publish_lag_seconds`, `exchange_outbox_publish_success_total`, `exchange_outbox_publish_failure_total`, `exchange_outbox_dlt_total`.

Если запускаете поверх старого стенда, сначала остановите старые контейнеры, чтобы освободить порты. Существующие PostgreSQL и MinIO тома сохраняют свои учётные данные. Укажите совпадающие значения в `.env`. Новая БД Notification использует отдельный том, данные старой БД автоматически не копируются. `docker compose down` останавливает стенд с сохранением томов.
