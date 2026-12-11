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
                .execute();
    }

    public List<OutboxMessage> claimBatch(int limit, int leaseSeconds) {
        // One statement: claims rows atomically and extends lease via available_at.
        String sql = """
                update outbox
                set attempts = attempts + 1,
                    available_at = now() + (? * interval '1 second')
                where id in (
                    select id from outbox
                    where published_at is null
                      and dead_at is null
                      and available_at <= now()
                    order by available_at, created_at, id
                    limit ?
                    for update skip locked
                )
                returning id, topic, key, event_type, payload::text as payload, trace_context,
                          created_at, published_at, attempts, available_at, dead_at, last_error
                """;
        return dsl.resultQuery(sql, leaseSeconds, limit).fetch(this::mapRaw);
    }

    public void markPublished(UUID id, Instant publishedAt) {
        dsl.update(OUTBOX)
                .set(OUTBOX.PUBLISHED_AT, publishedAt.atOffset(ZoneOffset.UTC))
                .set(LAST_ERROR, (String) null)
                .where(OUTBOX.ID.eq(id))
                .execute();
    }

    public void markDead(UUID id, Instant deadAt, String lastError) {
        dsl.update(OUTBOX)
                .set(DEAD_AT, deadAt.atOffset(ZoneOffset.UTC))
                .set(LAST_ERROR, truncate(lastError, 2000))
                .where(OUTBOX.ID.eq(id))
                .execute();
    }

    public void reschedule(UUID id, Instant availableAt, String lastError) {
        dsl.update(OUTBOX)
                .set(AVAILABLE_AT, availableAt.atOffset(ZoneOffset.UTC))
                .set(LAST_ERROR, truncate(lastError, 2000))
                .where(OUTBOX.ID.eq(id))
                .execute();
    }

    public long countDead() {
        Long count = dsl.selectCount().from(OUTBOX).where(DEAD_AT.isNotNull()).fetchOne(0, Long.class);
        return count == null ? 0L : count;
    }

    public long countPending() {
        Long count = dsl.selectCount().from(OUTBOX)
                .where(OUTBOX.PUBLISHED_AT.isNull().and(DEAD_AT.isNull()))
                .fetchOne(0, Long.class);
        return count == null ? 0L : count;
    }

    private OutboxMessage mapRaw(Record r) {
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
                r.get("last_error", String.class)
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
