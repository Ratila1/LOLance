package io.lolance.exchange.infrastructure.persistence;

import io.lolance.exchange.domain.model.OutboxMessage;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.JSONB;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import static io.lolance.exchange.infrastructure.jooq.tables.Outbox.OUTBOX;

@Repository
public class OutboxRepository {
    private final DSLContext dsl;

    private static final Field<Integer> ATTEMPTS = DSL.field("attempts", Integer.class);
    private static final Field<OffsetDateTime> AVAILABLE_AT = DSL.field("available_at", OffsetDateTime.class);
    private static final Field<OffsetDateTime> DEAD_AT = DSL.field("dead_at", OffsetDateTime.class);
    private static final Field<String> LAST_ERROR = DSL.field("last_error", String.class);
    private static final Field<Integer> DLT_ATTEMPTS = DSL.field("dlt_attempts", Integer.class);
    private static final Field<OffsetDateTime> DLT_PUBLISHED_AT = DSL.field("dlt_published_at", OffsetDateTime.class);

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

    public int deleteOlderThan(Instant cutoff, int batchSize) {
        OffsetDateTime cutoffAt = cutoff.atOffset(ZoneOffset.UTC);
        return dsl.deleteFrom(OUTBOX)
                .where(OUTBOX.ID.in(
                        dsl.select(OUTBOX.ID)
                                .from(OUTBOX)
                                .where(OUTBOX.CREATED_AT.lt(cutoffAt))
                                .orderBy(OUTBOX.CREATED_AT, OUTBOX.ID)
                                .limit(batchSize)))
                .execute();
    }
}
