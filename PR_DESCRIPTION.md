## PR: feat(notification): complete notification-service implementation (21 tasks)

### Summary
Implements the full **notification-service** as specified in `LOLance-spec.md` §8 (Даник2's responsibility). Includes all 21 implementation tasks, contracts module, security-starter library, 4 ADRs, docker-compose integration, and comprehensive test coverage.

---

### Changes by Module

#### 1. `contracts` (separate PR merged: `530566a`)
- **8 Kafka event records**: `TradeExecuted`, `NewsPublished`, `MemeListed`, `MemeDelisted`, `HypeEvent`, `OrderPlaced`, `OrderCancelled`, `PlayerRegistered`
- **Common interface**: `MemexEvent` with `eventId`, `occurredAt`, `schemaVersion`
- **JSON fixtures** in `fixtures/events/` + round-trip serialization tests
- **`Topics.java`** constants for all topic names
- Published as Gradle project dependency (no versioning needed)

#### 2. `libs/security-starter` (`23f550a`)
Shared Spring Security module (Nikita's responsibility per spec §3a):
- `ApiKeyAuthenticationFilter` + `ApiKeyVerifier` (SPI: `local` | `introspect` | `disabled`)
- `StaticTokenFilter` — constant-time comparison for `X-Internal-Token` / `X-Admin-Token`
- `ProblemAuthenticationEntryPoint` / `ProblemAccessDeniedHandler` → RFC 9457 `problem+json`
- Security headers, MDC `playerId`, metrics `security_auth_failures_total`
- Configuration via `lolance.security.*` properties
- Integrated in notification-service via `SecurityConfig`

#### 3. `services/notification-service` (21 commits: `7b6dced` → `b1541ec`)

| Task | Commit | Description |
|------|--------|-------------|
| 1 | `7b6dced` | Boot skeleton on port 8084, virtual threads, actuator, OTel, logstash JSON logs |
| 2 | `76e9fc0` | Flyway schema (8 tables) + jOOQ codegen via DDLDatabase |
| 3 | `0cbad61` | Kafka consumers with `ErrorHandlingDeserializer` → DLT for deserialize/processing errors |
| 4 | `e7e4e2a` | Trade ingestion: idempotent `daily_stats` upsert, `last_prices` latest per ticker |
| 5 | `49048b8` | Subscription matcher (pure domain): price crossing, news rules, one-shot deactivation |
| 6 | `a4ee9f9` | Kafka→RabbitMQ deduplication via `notification_log` (PK: subscription_id, event_id) |
| 7 | `68ea275` | RabbitMQ topology: 5-level retry ladder (TTL queues) + digest delay queue |
| 8 | `cb721b3` | `notify.send` consumer state machine: PENDING→SENDING→SENT/RETRY_SCHEDULED→FAILED_PERMANENT, stale lock recovery (≥60s) |
| 9 | `aa36ac6` | Dual-bucket rate limiter (Bucket4j + Caffeine): global 30/s + per-chat 1/s, blocking wait |
| 10 | `6bcfdd9` | Telegram sender with Resilience4j circuit breaker, 429 handling, permanent failure paths |
| 11 | `40384eb` | Retry routing (429-aware, no jitter below `retry_after`) + DLQ |
| 12 | `583d8a4` | Digest scheduler (cron 18:55) + delayed queue enqueue + startup catch-up (18:55–19:00) |
| 13 | `f6672dc` | Digest content: balance, P&L (closed + unrealized), top-3 movers by 24h change |
| 14 | `ddbda03` | Telegram bot polling: `/start <code>`, `/link`, `/subscriptions`, link codes TTL 10min |
| 15 | `0cc9f94` | REST API: CRUD `/api/subscriptions`, `POST /api/telegram/link`, `GET /api/me/subscriptions` |
| 16 | `7ff83f0` | Admin API: DLQ list/replay/delete, manual digest run, reconcile |
| 17 | `23f550a` | (security-starter — see above) |
| 18 | `890cb5e` | Observability: Micrometer metrics, MDC traceId/playerId, log masking for tokens |
| 19 | — | Multi-stage Dockerfile (non-root, layered JAR) |
| 20 | `b1541ec` | `deploy/docker-compose.yml` + Grafana dashboard (`deploy/grafana/dashboards/notification.json`) |
| 21 | `b1541ec` | **4 ADRs** in `docs/adr/`: retry/DLQ, deduplication, rate limiter, delayed messages TTL |

#### 4. `deploy/`
- `docker-compose.yml` — includes infra + notification service with healthchecks
- Grafana dashboard: queues, dispatch latency, rate limiter waits, DLQ size, circuit breaker state

#### 5. Root config
- `settings.gradle.kts` — multi-module: `contracts`, `libs:security-starter`, `services:*`
- `.env` — comprehensive environment template (114 lines, all vars documented)
- `.gitignore` — added `work/`, `scripts/`, `.opencode/`, `.superpowers/`

---

### Database Schema (8 tables)
```sql
subscriptions          -- user notification preferences
daily_stats            -- idempotent trade aggregations (PK: ticker, trade_date)
last_prices            -- latest price per ticker
notification_log       -- L1 dedup (PK: subscription_id, event_id)
sent_notifications     -- L2 dedup + state machine (PK: notification_id)
digest_runs            -- digest execution log
telegram_links         -- link_code → player_id mapping
chat_ratelimit         -- (optional) rate limiter persistence
```

---

### RabbitMQ Topology
```
notify.exchange (direct)
├── notify.send (routing: send) → consumer: DispatchService
├── notify.send.retry.5s   (TTL 5s)   → DLX → notify.exchange (send)
├── notify.send.retry.15s  (TTL 15s)  → DLX → notify.exchange (send)
├── notify.send.retry.45s  (TTL 45s)  → DLX → notify.exchange (send)
├── notify.send.retry.2m   (TTL 2m)   → DLX → notify.exchange (send)
├── notify.send.retry.5m   (TTL 5m)   → DLX → notify.exchange (send)
├── notify.dlq             (DLQ)
└── notify.digest.delay    (per-message TTL, NO queue-level TTL)
```

---

### Key Architecture Decisions (ADRs)
1. **Retry Scheme**: 5-level TTL ladder, 429-aware routing, trace context propagation
2. **Deduplication**: Two-level — Kafka→RabbitMQ (`notification_log`) + RabbitMQ→Telegram (`sent_notifications` state machine)
3. **Rate Limiter**: Dual bucket (global 30/s + per-chat 1/s), blocking wait, in-memory Caffeine (1h TTL)
4. **Delayed Messages**: Per-message TTL on dedicated queue (no plugin, no head-of-line blocking)

---

### Test Coverage
| Type | Count | Examples |
|------|-------|----------|
| Unit | 11 | `SubscriptionMatcherTest`, `ChatRateLimiterTest`, `RetryRouterTest`, `NotificationIdFactoryTest` |
| Integration (Testcontainers) | 15 | `TradeIngestIT`, `DispatchStateMachineIT`, `TelegramSenderIT`, `DigestDelayIT`, `SecurityIT`, `AdminApiIT` |
| Contract | 1 | `EventsRoundTripTest` (all 8 events) |
| Security Starter | 1 | `StaticTokenFilterTest` (constant-time comparison) |

---

### Security Matrix (per spec §3a.3)
| Path | Access |
|------|--------|
| `/actuator/health/**`, `/actuator/prometheus`, `/swagger-ui/**`, `/v3/api-docs/**` | Public |
| `/admin/**` | `ROLE_ADMIN` (`X-Admin-Token`) |
| `/api/**` | `ROLE_PLAYER` / `ROLE_MARKET_MAKER` (introspect via exchange `/api/me`) |

---

### Configuration Profiles
| Profile | Use Case | Key Differences |
|---------|----------|-----------------|
| `local` | Service on host, infra in compose | Log sender, rate limit off, polling off |
| `docker` | Full stack in compose | Telegram sender, polling on, rate limit on |
| `test` | Testcontainers | Flyway off, short retry intervals (100ms), rate limit off |

---

### Definition of Done Checklist
- [x] All 21 implementation tasks complete
- [x] Contracts module with 8 events + fixtures + tests
- [x] Security-starter integrated
- [x] Flyway migrations + jOOQ codegen
- [x] Kafka consumers with DLT
- [x] Two-level deduplication
- [x] RabbitMQ topology (retry ladder + digest delay)
- [x] Dispatch state machine with stale lock recovery
- [x] Dual-bucket rate limiter (Bucket4j)
- [x] Telegram sender + circuit breaker + 429 handling
- [x] Retry routing + DLQ
- [x] Digest scheduler + delayed queue + catch-up
- [x] Digest content (balance, P&L, top-3)
- [x] Telegram bot polling + link codes
- [x] REST API (subscriptions, telegram linking)
- [x] Admin API (DLQ, digest, reconcile)
- [x] Observability (metrics, MDC, log masking)
- [x] Dockerfile (multi-stage, non-root)
- [x] docker-compose.yml + Grafana dashboard
- [x] 4 ADRs documented
- [x] .env template with all variables
- [x] 27 tests (11 unit + 15 IT + 1 contract)

---

### Related
- Spec: `LOLance-spec.md` §8 (notification-service), §3a (security), §5 (infra), §6 (Kafka)
- Contracts PR: `530566a` (merged into this branch)
- ADRs: `docs/adr/0001-0004`

---

### How to Test Locally
```bash
# 1. Start infra
docker compose -f deploy/docker-compose.infra.yml up -d

# 2. Run service (profile local)
SPRING_PROFILES_ACTIVE=local ./gradlew :notification-service:bootRun

# 3. Run tests (requires Docker)
./gradlew :notification-service:test --no-daemon

# 4. Run contracts tests
./gradlew :contracts:test --no-daemon

# 5. Run security-starter tests
./gradlew :libs:security-starter:test --no-daemon
```

---

### Breaking Changes
None — this is a new service. Contracts module follows spec §6 exactly.

---

### Reviewers
Per spec §2.2: **Даник ↔ Даник2** (cross-review requirement)