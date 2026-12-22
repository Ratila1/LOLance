# ADR-0001: Exchange Kafka outbox, DLT и контракт событий

- Статус: Accepted (реализация в `feature/exchange`; 2026-12-22: in-app publisher `OutboxKafkaPublisher` восстановлен вместо Debezium-коннектора для exchange, чтобы метрики/алерты/DLT соответствовали ADR и исключить двойную публикацию; cleanup удаляет только терминальные строки `published_at`/`dead_at`)
- Дата: 2026-12-14
- Зона: `exchange-service`, `contracts`

## Контекст

Exchange должен публиковать доменные события (`trades`, `orders`, `players`) и потреблять события мемов (`memes`) без потери/двойной публикации при падениях, с наблюдаемым поведением при ошибках. По спецификации интеграции идут через Kafka, для DLT используется суффикс `.DLT`, события имеют envelope (`eventId`, `occurredAt`, `schemaVersion`).

## Решение

### 1. Transactional outbox для публикации

- Состояние домена и запись в `outbox` сохраняются в одной DB-транзакции (Spring `@Transactional`/`TransactionTemplate`).
- Публикация в Kafka выполняется отдельным publisher-процессом (`OutboxKafkaPublisher`, polling), а не внутри бизнес-транзакции и не через "publish after commit" без durable записи.
- Claim строк выполняется атомарно одним SQL `UPDATE ... WHERE id IN (SELECT ... FOR UPDATE SKIP LOCKED LIMIT n) RETURNING ...` с lease через `available_at`.
- После успешной отправки в Kafka строка помечается `published_at`.
- При ошибке отправки строка перепланируется (`available_at`), `attempts` увеличивается при claim.

### 2. DLT и ретраи

- При исчерпании попыток (`attempts >= maxAttempts`) publisher отправляет сообщение в DLT-топик `<topic>.DLT`, затем помечает outbox-строку как `dead`.
- DLT payload = оригинальный payload; добавляются headers: `dlt-original-topic`, `dlt-error-message` (+ базовые headers).
- Если публикация в DLT тоже упала, строка **не теряется**: она reschedule-ится и будет повторена позже.
- Consumer-side (`MemeEventsConsumer`) для ошибок обработки использует `DefaultErrorHandler` + `DeadLetterPublishingRecoverer` в `<topic>.DLT`.
- Backoff consumer retry: 1s, 2s, 4s, `maxElapsedTime=7000ms`; `IllegalArgumentException` не ретраится (сразу DLT).

### 3. Envelope и Kafka headers

- Payload envelope (producer): `eventId` (UUID), `eventType`, `schemaVersion=1`, `occurredAt` (ISO-8601).
- Kafka headers (outbox publisher): `event-id`, `event-type`, `outbox-id`, `schema-version`, optional `traceparent`.
- Ключ партиционирования: `ticker` для `orders/trades`, `playerId` для `players`.

### 4. События exchange

- Produces:
  - `orders`: `OrderPlaced`, `OrderPartiallyFilled`, `OrderFilled`, `OrderCancelled`, `OrderRejected`.
  - `trades`: `TradeExecuted` (`kind=MATCH|DELISTING_SETTLEMENT`).
  - `players`: `PlayerRegistered` (создание админом и self-registration; также при авто-создании MM на MemeListed).
- Consumes:
  - `memes`: `MemeListed`, `MemeDelisted`.

### 5. Поведение MemeListed / MemeDelisted

- `MemeListed` (идемпотентно):
  - создаёт инструмент `TRADING` (если нет);
  - создаёт/находит MARKET_MAKER игрока и аккаунт;
  - выдаёт MM полную эмиссию (`totalShares`) позицией;
  - эмитит `PlayerRegistered` для авто-созданного MM.
- `MemeDelisted` (идемпотентно):
  - переводит инструмент в `DELISTED`;
  - отменяет OPEN/PARTIALLY_FILLED заявки тикера, освобождает резервы, пишет audit/outbox `OrderCancelled` с `reason=DELISTED`;
  - закрывает оставшиеся позиции по `lastPriceMinor` в системный treasury как `TradeExecuted(kind=DELISTING_SETTLEMENT)`;
  - если `lastPriceMinor` отсутствует, позиция закрывается по 0 с warning (требует операционной проверки).

## Метрики

Реализовано в `exchange-service` (Micrometer):

- `exchange_outbox_pending` (gauge) — количество неопубликованных и не-dead outbox строк.
- `exchange_outbox_publish_success_total` (counter) — успешные публикации outbox.
- `exchange_outbox_publish_failure_total` (counter) — ошибки публикации (включая попытки, ушедшие в reschedule/DLT path).
- `exchange_outbox_dlt_total` (counter) — сообщения, опубликованные в DLT после исчерпания попыток.

Из спецификации (пока не реализовано / требует отдельного решения):
- `exchange_outbox_publish_lag_seconds` (gauge) — лаг публикации.
- `kafka_dlt_messages_total{topic}` через consumer/infra метрики.

## Поведение при ошибках / ограничения

- At-least-once доставка: consumer-ы должны дедуплицировать по `eventId` (в exchange memes-consumer идемпотентность обеспечена проверками состояния/существования).
- Unknown `event-type` в `memes` игнорируется с warning и ack.
- Невалидный payload/неизвестный формат, приводящий к `IllegalArgumentException` в обработчике, не ретраится и уходит в DLT (consumer error handler).
- Порядок событий по тикеру сохраняется за счёт ключа Kafka = `ticker` (для trades/orders).
- Ограничение текущей реализации: delist-path в `MemeEventService` использует собственные SQL/вставки и не проходит через `TradingService` ticker-lock/WebSocket broadcast; клиентский orderbook/WS может обновиться не полностью без отдельного refresh.

## Следствия

- Плюсы: нет потери событий при commit+crash, понятный DLT-путь, наблюдаемость outbox.
- Минусы: есть задержка публикации (poll interval), требуется дедупликация consumers, нужны алерты на рост `exchange_outbox_pending` и DLT.