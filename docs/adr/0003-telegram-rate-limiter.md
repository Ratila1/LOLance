# ADR 0003: Telegram Rate Limiter Design

## Status
Accepted

## Context
Telegram Bot API enforces strict rate limits:
- **Per-chat**: ~1 message/second (30 messages/second burst)
- **Global**: ~30 messages/second
- Exceeding limits returns HTTP 429 with `retry_after` seconds

The notification-service must:
- Never lose messages due to rate limiting (blocking wait, not drop)
- Respect both per-chat and global limits
- Distribute rate limit tokens fairly across chats
- Be configurable for testing (disabled in test profile)

## Decision
We implement a **dual-bucket** rate limiter using **Bucket4j** with **Caffeine** cache:

### Architecture
```
                    ┌─────────────────┐
                    │   Global Bucket │  (30 tokens/sec, refill 30/sec)
                    └────────┬────────┘
                             │
              ┌──────────────┼──────────────┐
              ▼              ▼              ▼
        ┌──────────┐   ┌──────────┐   ┌──────────┐
        │ Chat 123 │   │ Chat 456 │   │ Chat 789 │  (1 token/sec each)
        └──────────┘   └──────────┘   └──────────┘
```

### Implementation Details
- **Global Bucket**: Single `Bucket` instance, 30 tokens/sec refill
- **Per-Chat Buckets**: `ConcurrentMap<Long, Bucket>` backed by Caffeine
  - `expireAfterAccess(1 hour)` - evicts inactive chat buckets
  - Created on-demand via `computeIfAbsent`
  - 1 token/sec refill (greedy)
- **Acquisition Order**: Global first, then per-chat (both blocking)
- **Metrics**: `notification_rate_limited_total` incremented when wait > 0ms
- **Disable Flag**: `notification.rate-limit.enabled=false` skips all waiting

### Bucket4j Configuration
```java
// Per-chat
Bandwidth.classic(1, Refill.greedy(1, Duration.ofSeconds(1)))

// Global
Bandwidth.classic(30, Refill.greedy(30, Duration.ofSeconds(1)))
```

### Handling 429 from Telegram
When Telegram returns 429 with `retry_after`:
1. `RetryRouter` routes to first retry queue with TTL ≥ `retry_after * 1000ms`
2. **No jitter below** the `retry_after` value (Telegram requirement)
3. Message re-enters dispatch pipeline after queue TTL expires

### Rejected Alternatives
- **Token Bucket per Chat Only**: No global protection, could exceed 30/sec aggregate
- **Global Only**: Unfair - one busy chat could starve others
- **Drop on Rate Limit (tryConsume)**: Loses notifications - unacceptable
- **Redis-based Distributed Limiter**: Overkill for single-instance deployment
- **Fixed Window Counter**: Burst at window boundaries

## Consequences
- ✅ Guarantees no message loss due to rate limiting
- ✅ Fair distribution across chats
- ✅ Respects Telegram's limits precisely
- ✅ In-memory, no external dependency (matches single-instance constraint)
- ✅ Testable with disabled flag and short TTLs
- ⚠️ In-memory state lost on restart (acceptable - rate limit resets)
- ⚠️ Caffeine cache grows with active chats (bounded by 1h TTL)

## Related
- LOLance-spec.md §8.5, §15 (row 11 - capricious external API)
- Implementation: `ChatRateLimiter`, `RateLimiterConfig`, `RetryRouter`