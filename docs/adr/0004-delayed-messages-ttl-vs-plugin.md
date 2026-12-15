# ADR 0004: Delayed Messages — Per-Message TTL vs Delayed Message Plugin

## Status
Accepted

## Context
The notification-service needs to schedule daily digest notifications for 19:00 local time (Europe/Minsk by default). The scheduler runs at 18:55 and must enqueue messages that will be delivered exactly at 19:00.

Options considered:
1. **RabbitMQ Delayed Message Plugin** - native delayed message support
2. **Per-Message TTL** - standard RabbitMQ feature using `expiration` header
3. **Application-Level Scheduler** - Quartz or Spring `@Scheduled` with in-memory queue
4. **Dead Letter Queue TTL Chain** - republish with TTL until target time

## Decision
We use **Per-Message TTL (expiration header)** on a dedicated `notify.digest.delay` queue.

### Implementation
```
┌─────────────────────────────────────────────────────────────────┐
│                    notify.exchange                               │
│                   (direct, durable)                              │
└──────────────────────────┬──────────────────────────────────────┘
                           │ routing key: "digest.delay"
                           ▼
┌─────────────────────────────────────────────────────────────────┐
│              notify.digest.delay (Queue)                         │
│  • Durable: true                                                │
│  • NO x-message-ttl (critical!)                                 │
│  • Per-message expiration set at publish time                   │
└──────────────────────────┬──────────────────────────────────────┘
                           │
              (after expiration, message becomes ready for consumption)
                           ▼
                    Consumer picks up at ~19:00
```

### Key Design Points
1. **No Queue-Level TTL**: `notify.digest.delay` has **NO** `x-message-ttl` argument
   - If queue-level TTL were set, it would cause Head-of-Line Blocking
   - Messages with different expiration times would be blocked by the earliest one
2. **Per-Message Expiration**: Set via `message.getMessageProperties().setExpiration(String.valueOf(ms))`
   - Calculated as `max(1000, targetTime - now)` at enqueue time (18:55)
   - Minimum 1 second to avoid RabbitMQ issues with 0 expiration
3. **Idempotent Enqueue**: `notificationId = SHA-256(subscriptionId + ":" + digestDay + ":manual:" + runId)`
   - Prevents duplicate digests on restart during catch-up window (18:55–19:00)
4. **Catch-Up on Startup**: If service starts in [18:55, 19:00), `DigestCatchUpListener` enqueues immediately

### Why Not Delayed Message Plugin?
| Factor | Per-Message TTL | Delayed Message Plugin |
|--------|-----------------|------------------------|
| Dependency | None (built-in) | Additional plugin |
| Operational | Standard RabbitMQ | Requires plugin install/management |
| Head-of-Line Blocking | Avoided (no queue TTL) | Same issue if not careful |
| Precision | ~ms accuracy | ~ms accuracy |
| Testing | Works with test TTLs | Requires plugin in test containers |

### Why Not Application-Level Scheduler?
- Single-instance constraint means in-memory scheduler works, but:
- Requires persistent state for survival across restarts
- More complex than RabbitMQ's built-in mechanism
- RabbitMQ provides durability and ordering guarantees

### Why Not DLQ TTL Chain?
- Would require 5+ republishes for a 5-minute delay (inefficient)
- More complex routing topology
- Harder to reason about timing precision

## Consequences
- ✅ No additional RabbitMQ dependencies
- ✅ No head-of-line blocking (critical for multiple digests with different times)
- ✅ Survives broker restarts (messages persisted)
- ✅ Precise timing (± RabbitMQ scheduling granularity)
- ✅ Works with standard RabbitMQ 4 management image
- ⚠️ Requires RabbitMQ 3.8+ for reliable per-message TTL
- ⚠️ Clock skew between scheduler and broker affects precision (mitigated by single-instance)

## Related
- LOLance-spec.md §8.5, §8.8
- Implementation: `DigestScheduler`, `DigestEnqueuer`, `DigestClock`, `RabbitTopologyConfig` (no x-message-ttl on digest delay queue)