package io.lolance.exchange.infrastructure.persistence;

import io.lolance.exchange.domain.model.OutboxMessage;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.JSONB;
import org.jooq.Record;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static io.lolance.exchange.infrastructure.jooq.tables.Outbox.OUTBOX;

@Repository
public class OutboxRepository {
    private final DSLContext dsl;

    private static final Field<Integer> ATTEMPTS = DSL.field("attempts", Integer.class);
    private static final Field<OffsetDateTime> AVAILABLE_AT = DSL.field("available_at", OffsetDateTime.class);
    private static final Field<OffsetDateTime> DEAD_AT = DSL.field("dead_at", OffsetDateTime.class);
    private static final Field<String> LAST_ERROR = DSL.field("last_error", String.class);
    // Not in jOOQ codegen until V5 is applied to the live DB used for codegen.
    private static final Field<Integer> DLT_ATTEMPTS = DSL.field("dlt_attempts", Integer.class);
    private static final Field<OffsetDateTime> DLT_PUBLISHED_AT = DSL.field("dlt_published_at", OffsetDateTime.class);
    private static final Field<OffsetDateTime> PUBLISHED_AT_F = DSL.field("published_at", OffsetDateTime.class);

    public OutboxRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    public void insert(OutboxMessage message) {
        dsl.insertInto(OUTBOX)
                .set(OUTBOX.ID, message.id())
                .set(OUTBOX.TOPIC, message.topic())
                .set(OUTBOX.KEY, message.key())
                .set(OUTBOX.EVENT_TYPE, message.eventType())
                .set(OUTBOX.PAYLOAD, JSONB.valueOf(message.payloadJson()))
                .set(OUTBOX.TRACE_CONTEXT, message.traceContext())
                .set(OUTBOX.CREATED_AT, message.createdAt().atOffset(ZoneOffset.UTC))
                .set(OUTBOX.PUBLISHED_AT, message.publishedAt() == null ? null : message.publishedAt().atOffset(ZoneOffset.UTC))
                .set(ATTEMPTS, message.attempts())
                .set(AVAILABLE_AT, message.availableAt().atOffset(ZoneOffset.UTC))
                .set(DEAD_AT, message.deadAt() == null ? null : message.deadAt().atOffset(ZoneOffset.UTC))
                .set(LAST_ERROR, message.lastError())
                .set(DLT_ATTEMPTS, message.dltAttempts())
                .set(DLT_PUBLISHED_AT, message.dltPublishedAt() == null ? null : message.dltPublishedAt().atOffset(ZoneOffset.UTC))
                .execute();
    }

    /**
     * Retention cleanup: deletes only terminal rows (published or dead) older than the cutoff.
     * Unpublished non-dead rows are never removed so a Kafka outage cannot lose events.
     */
    public int deleteOlderThan(Instant cutoff, int batchSize) {
        OffsetDateTime cutoffAt = cutoff.atOffset(ZoneOffset.UTC);
        return dsl.deleteFrom(OUTBOX)
                .where(OUTBOX.ID.in(
                        dsl.select(OUTBOX.ID)
                                .from(OUTBOX)
                                .where(OUTBOX.CREATED_AT.lt(cutoffAt))
                                .and(OUTBOX.PUBLISHED_AT.isNotNull().or(DEAD_AT.isNotNull()))
                                .orderBy(OUTBOX.CREATED_AT, OUTBOX.ID)
                                .limit(batchSize)))
                .execute();
    }

    public List<OutboxMessage> claimBatch(int limit, int leaseSeconds) {
        // One statement: claims rows atomically and extends lease via available_at.
        // Per-key ordering: only the earliest unpublished/un-dead row per (topic,key) is
        // claimable. A failed row rescheduled into the future therefore blocks later
        // same-key rows until it is published or dead (intended head-of-line blocking).
        // Published/dead rows never block.
        String sql = """
                update outbox
                set attempts = attempts + 1,
                    available_at = now() + (? * interval '1 second')
                where id in (
                    select id from outbox
                    where published_at is null
                      and dead_at is null
                      and available_at <= now()
                      and not exists (
                          select 1 from outbox e
                          where e.topic = outbox.topic
                            and e.key = outbox.key
                            and e.published_at is null
                            and e.dead_at is null
                            and (e.created_at, e.id) < (outbox.created_at, outbox.id)
                      )
                    order by available_at, created_at, id
                    limit ?
                    for update skip locked
                )
                returning id, topic, key, event_type, payload::text as payload, trace_context,
                          created_at, published_at, attempts, available_at, dead_at, last_error,
                          dlt_attempts, dlt_published_at
                """;
        return dsl.resultQuery(sql, leaseSeconds, limit).fetch(this::mapRaw);
    }

    // Guarded terminal/reschedule updates: attempts acts as a version. A re-claim after
    // lease expiry increments attempts, so a stale publisher's update affects 0 rows.
    public int markPublished(UUID id, Instant publishedAt, int claimedAttempts) {
        return dsl.update(OUTBOX)
                .set(OUTBOX.PUBLISHED_AT, publishedAt.atOffset(ZoneOffset.UTC))
                .set(LAST_ERROR, (String) null)
                .where(OUTBOX.ID.eq(id))
                .and(PUBLISHED_AT_F.isNull())
                .and(DEAD_AT.isNull())
                .and(ATTEMPTS.eq(claimedAttempts))
                .execute();
    }

    public int markDead(UUID id, Instant deadAt, String lastError, int claimedAttempts) {
        return dsl.update(OUTBOX)
                .set(DEAD_AT, deadAt.atOffset(ZoneOffset.UTC))
                .set(LAST_ERROR, truncate(lastError, 2000))
                .where(OUTBOX.ID.eq(id))
                .and(PUBLISHED_AT_F.isNull())
                .and(DEAD_AT.isNull())
                .and(ATTEMPTS.eq(claimedAttempts))
                .execute();
    }

    public int reschedule(UUID id, Instant availableAt, String lastError, int claimedAttempts) {
        return dsl.update(OUTBOX)
                .set(AVAILABLE_AT, availableAt.atOffset(ZoneOffset.UTC))
                .set(LAST_ERROR, truncate(lastError, 2000))
                .where(OUTBOX.ID.eq(id))
                .and(PUBLISHED_AT_F.isNull())
                .and(DEAD_AT.isNull())
                .and(ATTEMPTS.eq(claimedAttempts))
                .execute();
    }

    public int markDltPublished(UUID id, Instant dltPublishedAt, int claimedAttempts) {
        return dsl.update(OUTBOX)
                .set(DLT_PUBLISHED_AT, dltPublishedAt.atOffset(ZoneOffset.UTC))
                .where(OUTBOX.ID.eq(id))
                .and(PUBLISHED_AT_F.isNull())
                .and(DEAD_AT.isNull())
                .and(ATTEMPTS.eq(claimedAttempts))
                .execute();
    }

    /**
     * Guarded increment of dlt_attempts.
     * @return new dlt_attempts value, or -1 if the guard matched 0 rows (stale claim).
     */
    public int incrementDltAttempts(UUID id, int claimedAttempts, String lastError) {
        String sql = """
                update outbox
                set dlt_attempts = dlt_attempts + 1,
                    last_error = ?::text
                where id = ?
                  and published_at is null
                  and dead_at is null
                  and attempts = ?
                returning dlt_attempts
                """;
        Integer value = dsl.resultQuery(sql, truncate(lastError, 2000), id, claimedAttempts)
                .fetchOne(0, Integer.class);
        return value == null ? -1 : value;
    }

    public long countDead() {
        Long count = dsl.selectCount().from(OUTBOX).where(DEAD_AT.isNotNull()).fetchOne(0, Long.class);
        return count == null ? 0L : count;
    }

    public long countPending() {
        return stats().pending();
    }

    /**
     * Pending backlog and age of the oldest unpublished row in one round trip.
     * The oldest row drives the publish-lag gauge (now - created_at).
     */
    public OutboxStats stats() {
        var row = dsl.select(DSL.count(), DSL.min(OUTBOX.CREATED_AT))
                .from(OUTBOX)
                .where(OUTBOX.PUBLISHED_AT.isNull().and(DEAD_AT.isNull()))
                .fetchOne();
        long pending = row == null ? 0L : row.get(0, Integer.class).longValue();
        OffsetDateTime oldest = row == null ? null : row.get(1, OffsetDateTime.class);
        return new OutboxStats(pending, oldest == null ? null : oldest.toInstant());
    }

    public record OutboxStats(long pending, Instant oldestCreatedAt) {
    }

    private OutboxMessage mapRaw(Record r) {
        Integer dltAttempts = r.get("dlt_attempts", Integer.class);
        return new OutboxMessage(
                r.get("id", UUID.class),
                r.get("topic", String.class),
                r.get("key", String.class),
                r.get("event_type", String.class),
                r.get("payload", String.class),
                r.get("trace_context", String.class),
                toInstant(r.get("created_at", OffsetDateTime.class)),
                toInstant(r.get("published_at", OffsetDateTime.class)),
                r.get("attempts", Integer.class) == null ? 0 : r.get("attempts", Integer.class),
                toInstant(r.get("available_at", OffsetDateTime.class)),
                toInstant(r.get("dead_at", OffsetDateTime.class)),
                r.get("last_error", String.class),
                dltAttempts == null ? 0 : dltAttempts,
                toInstant(r.get("dlt_published_at", OffsetDateTime.class))
        );
    }

    private static Instant toInstant(OffsetDateTime ts) {
        return ts == null ? null : ts.toInstant();
    }

    private static String truncate(String value, int max) {
        if (value == null) return null;
        return value.length() <= max ? value : value.substring(0, max);
    }
}
