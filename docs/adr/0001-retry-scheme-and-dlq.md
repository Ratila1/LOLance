# ADR 0001: Retry Scheme and DLQ Design

## Status
Accepted

## Context
The notification-service needs to handle transient failures when sending notifications to Telegram. The retry scheme must:
- Provide exponential backoff with jitter
- Handle Telegram's 429 rate limit responses with `retry_after`
- Move permanently failed messages to a Dead Letter Queue (DLQ)
- Preserve trace context across retries

## Decision
We implement a 5-level retry ladder using RabbitMQ TTL-based delayed queues:

| Attempt | Queue | TTL | Routing Key |
|---------|-------|-----|-------------|
| 0 (initial) | `notify.send` | N/A | `send` |
| 1 | `notify.send.retry.5s` | 5s | `retry.5s` |
| 2 | `notify.send.retry.15s` | 15s | `retry.15s` |
| 3 | `notify.send.retry.45s` | 45s | `retry.45s` |
| 4 | `notify.send.retry.2m` | 2m | `retry.2m` |
| 5 | `notify.send.retry.5m` | 5m | `retry.5m` |
| 6+ (max retries exceeded) | `notify.dlq` | N/A | `dlq` |

### Key Design Points:
1. **Retry Exchange**: All retry queues DLX back to `notify.exchange` with routing key `send`
2. **Per-Message TTL**: Each retry message gets expiration header matching the queue TTL (±15% jitter)
3. **429 Handling**: When Telegram returns 429 with `retry_after`, we route to the first queue with TTL ≥ `retry_after * 1000ms` (no jitter below this value)
4. **DLQ Entry**: After 5 retries (attempt=5), message goes to `notify.dlq` with `x-attempt=5`
5. **Trace Context**: `traceparent` header is copied across all retries
6. **DB State**: Before each retry publish, we mark the notification as `RETRY_SCHEDULED` in the database (UPSERT)

### Rejected Alternatives:
- **RabbitMQ Delayed Message Plugin**: Adds operational dependency, not available in standard RabbitMQ 4
- **Single Queue with Priority**: Doesn't provide clean TTL-based delays
- **Application-Level Scheduling**: Would require persistent scheduler state, more complex

## Consequences
- ✅ Clean separation of concerns via RabbitMQ topology
- ✅ Automatic retry handling without application timers
- ✅ Observability via queue metrics
- ⚠️ Requires careful TTL configuration in test vs prod profiles
- ⚠️ DLQ messages need manual replay via admin API

## Related
- LOLance-spec.md §8.4–8.5
- Implementation: `RabbitTopologyConfig`, `RetryRouter`, `DlqRouter`