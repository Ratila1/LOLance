# ADR 0002: Two-Level Deduplication Design

## Status
Accepted

## Context
The notification-service must guarantee exactly-once delivery of notifications despite:
- Kafka redelivery (consumer crashes after processing but before commit)
- RabbitMQ redelivery (consumer crashes after sending but before ack)
- Concurrent consumers processing the same message

We need atomic deduplication at two levels:
1. **Kafka → RabbitMQ (Level 1)**: Prevent duplicate `SendNotification` messages entering the dispatch pipeline
2. **RabbitMQ → Telegram (Level 2)**: Prevent sending the same notification twice to Telegram

## Decision

### Level 1: Kafka Deduplication (`notification_log` table)
- **Key**: `(subscription_id, event_id)` - composite PK
- **Mechanism**: `INSERT ... ON CONFLICT DO NOTHING` in the same transaction as subscription matching
- **Scope**: Per-subscription, per-source-event (TradeExecuted or NewsPublished)
- **One-Shot Handling**: If subscription has `one_shot=true`, also `UPDATE subscriptions SET active=false` in same transaction
- **Atomicity**: Matching, log insert, and one-shot deactivation happen in single `@Transactional` boundary

### Level 2: Dispatch Deduplication (`sent_notifications` table)
- **Key**: `notification_id` (SHA-256 of `subscription_id:source_id`) - PK
- **State Machine**: `PENDING → SENDING → SENT | RETRY_SCHEDULED → SENDING → ... → FAILED_PERMANENT`
- **Acquisition Logic**:
  1. Fast path: `statusOf()` → skip if `SENT` or `FAILED_PERMANENT`
  2. Fresh `SENDING` (< 60s): skip (concurrent delivery in progress)
  3. Stale `SENDING` (≥ 60s): `acquireStale()` → reacquire
  4. `RETRY_SCHEDULED`: `acquireRetryScheduled()` → reacquire
  5. `PENDING`: `acquireSending()` → first attempt
- **Concurrency**: PostgreSQL row-level locks via `SELECT ... FOR UPDATE` (implicit in UPDATE ... WHERE)
- **Race Test**: Two concurrent deliveries of same `notificationId` → exactly one succeeds (Review Focus #1)

### Notification ID Generation
```
notificationId = SHA-256(subscriptionId + ":" + sourceEventId)  // hex, 64 chars
digestId = SHA-256(subscriptionId + ":" + digestDay + ":manual:" + runId)
```

### Rejected Alternatives
- **Kafka Consumer Offset Management Only**: Doesn't protect against crashes between processing and commit
- **In-Memory Deduplication**: Lost on restart, doesn't work with multiple instances
- **Single-Level Deduplication**: Either misses RabbitMQ-level duplicates or requires distributed lock

## Consequences
- ✅ Exactly-once semantics end-to-end
- ✅ Survives restarts and crashes
- ✅ Handles concurrent consumers correctly
- ✅ Works with single-instance deployment constraint
- ⚠️ Requires PostgreSQL (not in-memory)
- ⚠️ `notification_log` grows unbounded (cleanup strategy needed for production)

## Related
- LOLance-spec.md §8.3, §8.7
- Implementation: `SubscriptionMatchingServiceImpl`, `SentNotificationRepository`, `NotificationDispatchService`