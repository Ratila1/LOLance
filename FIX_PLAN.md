# План фиксов exchange-service

Источник: [review.md](review.md) — 34 findings (3 Blocker, 10 High, 15 Medium, 6 Low).
Принцип: фазы идут от «сервис вообще работает и не теряет деньги» к «быстро и красиво».
Каждая фаза — отдельный PR, после каждой `gradlew test` зелёный, прод-код не трогаем без теста на finding.

```mermaid
flowchart TD
    P0["Фаза 0: разблокировать сборку<br/>(BOM, baseline тестов)"] --> P1["Фаза 1: деньги и секреты<br/>(secrets, delist, идемпотентность)"]
    P1 --> P2["Фаза 2: auth hardening"]
    P1 --> P3["Фаза 3: WS после коммита"]
    P1 --> P4["Фаза 4: outbox/consumer надёжность"]
    P3 --> P5["Фаза 5: матчинг — перф и корректность чтений"]
    P4 --> P5
    P2 --> P6["Фаза 6: bootstrap-гонки и rate-limit"]
    P5 --> P7["Фаза 7: Medium/Low хвост + CI гейты"]
    P6 --> P7
```

---

## Фаза 0 — Разблокировать сборку (PR-0, ~30 мин)

**Findings:** Blocker #1 (BOM).

1. Пересохранить `infrastructure/ratelimit/RateLimitConfig.java` в UTF-8 без BOM.
2. Зафиксировать baseline: `./gradlew test` —record, какие тесты красные до фиксов (иначе нечем доказывать регрессии дальше).
3. `.editorconfig`: `charset = utf-8` для `*.java` — чтобы редактор не внёс BOM снова.

**Приёмка:** `compileJava` проходит, тестовый прогон воспроизводим, список pre-existing failures записан в PR.

## Фаза 1 — Деньги и доступ (PR-1, критично, ~1 день)

**Findings:** Blocker #2 (delist), Blocker #3 (secrets), High #1 (идемпотентность).

1. **Секреты без дефолтов.** `application.yml:60-64`: убрать fallback'и у `INTERNAL_TOKEN`, `ADMIN_TOKEN`, `JWT_SECRET`;
   startup-валидация: секрет ≥32 байт энтропии и не равен известным dev-значениям, иначе fail-fast.
   Ротировать все три. Пароль из `build.gradle.kts:64-65` — в env.
2. **Делистинг.** `MemeEventService.java:194`: не проводить сетлмент через аккаунт с `CHECK balance>=0`:
   либо treasury-ledger для `SYSTEM`, либо письма без денежной ноги (эмиссия/погашение позиций).
   Заодно убрать «защитные клампы» (`:165,:171,:185`): на отрицательном резерве/незакрытой позиции — падение транзакции, а не молчаливый clamp.
3. **Идемпотентность.** `TradingService.java:239-299,577-588`: вставлять строку ключа (с хэшем запроса)
   **первым** действием транзакции до reserve/match; unique-violation → откат и возврат сохранённого ордера.
   `DuplicateKeyException` после сайд-эффектов не глотать. На lock'е инструмента — повторный `find` как второй рубеж.

**Приёмка (новые тесты):**
- delist с открытыми позициями сетлится полностью, позиции закрыты, красный тест до фикса;
- два параллельных одинаковых submit (разные потоки/инстансы) = одна сделка, второй ответ = первый ордер;
- старт без env-секретов падает; с dev-значениями падает.

## Фаза 2 — Auth hardening (PR-2, ~1 день)

**Findings:** High #2 (JWT overwrite), High #3 (blocked по JWT), High #4 (login), Mediums про токены/ключи.

1. `JwtAuthenticationFilter`: тот же null-guard, что у остальных фильтров; при ошибке парсинга не чистить чужую аутентификацию.
   Одна документированная политика приоритета кред.
2. Проверка `PlayerStatus.ACTIVE` на JWT-пути (фильтр или оба `requirePlayer`) — симметрично API-key пути.
3. `AuthService.login`: dummy-hash `matches` для неизвестного email (timing-oracle), enforcement `failedLoginCount`
   (lockout/backoff), единый `401 INVALID_CREDENTIALS` без различения состояний после верного пароля.
4. Email-токены: хранить `SHA-256(token)`; выкуп атомарно одним UPDATE … `WHERE used_at IS NULL AND expires_at>now RETURNING`;
   resend инвалидирует все outstanding токены.
5. Confirm: POST вместо GET, токен не в URL-логах, `Cache-Control: no-store`; письмо — через `afterCommit`/outbox, не внутри транзакции регистрации.
6. Register/resend — единообразные ответы без existence-oracle.
7. API-ключи: `expires_at` (≤90д), проверка в `findActiveByHash`, вызывать `markUsed` (сэмплированно).
8. Завершить diff `AuthService`: либо публиковать `PlayerRegistered` в `register()` по образцу `AdminPlayerService`, либо убрать мёртвые поля/импорты.

**Приёмка:** смешанные креды (valid key + valid чужим JWT / + expired Bearer) ведут себя по политике; заблокированный игрок с живым JWT получает 403 на orders/rotate; параллельный confirm одного токена = один JWT; перебор пароля упирается в lockout.

## Фаза 3 — WebSocket после коммита (PR-3, ~полдня)

**Findings:** High #3 (broadcast-in-tx), High #10 (blocking send), Mediums WS.

1. `TradingService`: собрать broadcast'ы, отправить из `TransactionSynchronization.afterCommit`; сокетное I/O — с торгового потока.
2. Per-session сериализующая очередь с ограниченным бэклогом, close/drop при переполнении и ошибке send; удаление мёртвых сессий из реестров.
3. `UserOrdersWebSocketHandler`: add/remove через атомарный `compute` (гонка осиротевшей сессии).
4. `WebSocketAuthInterceptor`: reject handshake при присутствующем-но-невалидном токене; токен не в query (header/короткоживущий ticket);
   `allowedOrigins` — из конфига, не `"*"`; null-check поля `type` в subscribe + catch `RuntimeException`.
5. Лимиты сессий/idle-timeout в `WebSocketConfig`.

**Приёмка:** откат транзакции после fill не шлёт broadcast (тест с фейлом коммита); медленный клиент не блокирует доставку остальным и торговую транзакцию; конкурентные broadcast'ы на одну сессию не падают.

## Фаза 4 — Outbox и Kafka consumer (PR-4, ~1 день)

**Findings:** High #4–#8 (lease, off-by-one, порядок, DLT-цикл, дроп неизвестных), Mediums дедуп/retry.

1. **Инвариант попыток:** одно правило (claimed = совершённая попытка): `attempts >= maxAttempts` в failure-обработчике
   или инкремент только при failure. Тест последовательности claim→failure→DLT.
2. **Lease vs батч:** бюджет публикации батча ≪ lease (меньший батч и/или асинхронные send'ы, lease с запасом);
   терминальные UPDATE — с guard'ами `published_at IS NULL AND dead_at IS NULL` и claim-token.
3. **Порядок по ключу:** публиковать только самую раннюю неопубликованную строку ключа; retry'ющаяся строка не пропускает новые.
4. **DLT:** ограниченный `dlt_attempts` + терминальное состояние с алертом; исход send'а в Kafka отделить от исхода `markPublished` —
   успешный send никогда не уходит в DLT при падении пометки.
5. **Дедуп:** один UUID на outbox-id, заголовок и payload `eventId`; consumer ведёт processed-events таблицу и дедупит в той же транзакции, что и эффект.
6. **Consumer политика:** unknown `event-type`/отсутствие заголовка/неподдерживаемый `schemaVersion` — не ack'ать молча, а в DLT;
   permanent-ошибки (`ApiException`-валидации, Jackson, unique-violation дубля `MemeListed`) — not-retryable сразу в DLT,
   retryable только транзиентные DB/Kafka. Интеграционный тест: offset/DLT поведение при manual ack.
7. Backoff — экспоненциальный с джиттером, независимый от lease.

**Приёмка:** симуляция «Kafka лежит → поднялась» доставляет всё без дублей и в порядке по ключу; падение `markPublished` после send не плодит DLT; неизвестное событие уезжает в DLT, а не теряется.

## Фаза 5 — Матчинг: корректность и производительность (PR-5, ~1 день)

**Findings:** High #5 (вся книга FOR UPDATE), Mediums — lock ordering, torn reads, priceMinor, avg price.

1. **Bounded book load:** встречная книга только до покрытия количества агрессора (`SUM(remaining) OVER (ORDER BY price, seq)`),
   следующий кусок — по необходимости. Стакан для UI — SQL-агрегация `GROUP BY price … LIMIT depth`.
2. **Lock ordering:** единый порядок во всех трёх сервисах (инструмент → ордера по id → аккаунты по playerId → позиции по (playerId,ticker));
   retry `40P01`/serialization на границе `tx.execute`.
3. **Чтения:** portfolio/orderbook/reconcile — одна read-only транзакция или joined-запрос; reconcile с пагинацией и join игроков (убрать N+1 и `orElseThrow` на всю выдачу).
4. **Валидация сумм:** `@Max` на `priceMinor` от потолка баланса; `ArithmeticException` → 422; диапазоны `totalShares/initialPriceMinor` в `validateListed`, out-of-range события — терминальные.
5. **Средняя цена:** хранить кумулятивную стоимость позиции (`cost_minor`, миграция), avg выводить при чтении; убрать 4 копии формулы в одну функцию.
6. Удалить мёртвую копию `ExchangeCoreService.applyTrade` (или единый путь), починить расхождение гардов.

**Приёмка:** книга из 10k ордеров не лочится целиком (замер времени/локов в тесте); встречные сделки не дедлочатся под нагрузкой; `priceMinor=Long.MAX/2` даёт 422; avg после серии покупок сходится с ручным расчётом.

## Фаза 6 — Bootstrap-гонки и rate-limit (PR-6, ~полдня)

**Findings:** Mediums — MM bootstrap, duplicate listing, ключи лимитера, покрытие, Flyway-индексы.

1. Singleton-игроки MM/SYSTEM: advisory lock или partial unique index по `kind` + insert-or-return;
   `registerInstrument` и листинг: unique-violation → идемпотентный успех / 409, а не 500 и не DLT-«яд».
2. **Rate-limit:** ключ бакета — только аутентифицированный principal или доверенный IP (trusted-proxy-aware XFF);
   MM-лимит — только аутентифицированному MM (убрать префикс `mm_` для чужих); атомарный Lua-скрипт окна с гарантированным TTL;
   эвикция fallback-бакетов (Caffeine expireAfterAccess); явное решение fail-open/fail-closed продублировать в ADR;
   расширить покрытие на `/admin/**` и `/api/internal/**` при необходимости.
3. **Flyway V3:** индекс `(available_at, created_at, id)` partial по предикату claim'а, `CONCURRENTLY` в своей миграции; дроп устаревшего V1-индекса;
   CHECK `attempts>=0` и `NOT (published_at NOT NULL AND dead_at NOT NULL)`.

**Приёмка:** параллельные листинги разных мемов создают одного MM; ротация фейковых `X-API-Key`/`X-Forwarded-For` и префикса `mm_` не сбрасывает лимит; `429` + заголовки покрыты тестами для Redis и fallback.

## Фаза 7 — Хвост Medium/Low и CI-гейты (PR-7, ~полдня)

1. Jackson 3: заменить `com.fasterxml.jackson` в WS-хендлерах и тестах на `tools.jackson`; исключить Jackson 2 из `jjwt-jackson 0.12.6` (проверить `dependencyTree`).
2. `@Valid` на `AdminInstrumentController` создании инструмента.
3. Пагинация: offset в `long`, кап `page`; `ApiExceptionHandler.handleOther` — логировать исключение; `IllegalArgumentException` → фиксированный detail без эха сообщения.
4. CORS: перечислить заголовки вместо `*`, CORS через `HttpSecurity.cors()`, credentials только при cookie-auth.
5. `tickerLocks` → striped locks (фикс. массив по хэшу) вместо растущей ConcurrentHashMap; не тегировать метрики сырым тикером без реестра.
6. Aggressor partial fill — эмитить `OrderPartiallyFilled` симметрично resting-стороне; null-гарды на входе `TradingService` (defense-in-depth).
7. **CI гейты:** подключить `jacocoTestCoverageVerification` к `check`; тест на некатящийся BOM-паттерн; scan на Jackson2/Flyway-окружение; интеграционные тесты из фаз 1–6 в пайплайне (Testcontainers Postgres уже есть, добавить Kafka там, где проверяется consumer).

**Приёмка:** `dependencyTree` без Jackson 2; `check` падает при регрессии покрытия; все находки review.md закрыты или явно перенесены в follow-up с причиной.

---

## Сводка PR и зависимостей

| PR | Фаза | Что чинит | Зависит от |
|---|---|---|---|
| PR-0 | Сборка | Blocker BOM | — |
| PR-1 | Деньги/доступ | Blocker delist, Blocker secrets, High идемпотентность | PR-0 |
| PR-2 | Auth | High JWT-фильтр, blocked, login; Medium токены/ключи | PR-0 |
| PR-3 | WebSocket | High broadcast-in-tx, blocking send | PR-1 (TradingService) |
| PR-4 | Outbox/Kafka | High lease/attempts/порядок/DLT/consumer | PR-1 (delist guard'ы) |
| PR-5 | Матчинг | High book load; Medium locks/reads/цены | PR-1, PR-3 |
| PR-6 | Bootstrap/rate-limit | Medium гонки, лимитер, Flyway | PR-2 (principal для лимитера) |
| PR-7 | Хвост/CI | Medium/Low все остальные | PR-1..PR-6 |

Low-находки, осознанно оставленные на потом (не блокируют): `tickerLocks` striping — в PR-7; service-boundary null-гарды — PR-7;
CORS `*` headers — PR-7. Ни одна фаза не требует смены архитектуры или новых сервисов.
