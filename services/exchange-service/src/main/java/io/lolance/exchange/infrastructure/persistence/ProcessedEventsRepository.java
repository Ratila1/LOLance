package io.lolance.exchange.infrastructure.persistence;

import org.jooq.DSLContext;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

@Repository
public class ProcessedEventsRepository {
    private final DSLContext dsl;

    public ProcessedEventsRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    /**
     * @return true if this caller recorded the event (first delivery),
     *         false if the event_id was already present (duplicate).
     * Must be called inside the same transaction as the event effect.
     */
    public boolean tryRecord(UUID eventId, String topic, Integer partition, Long consumerOffset, Instant processedAt) {
        // Plain SQL: processed_events is not in jOOQ codegen until V5 is applied to the live DB.
        String sql = """
                insert into processed_events (event_id, topic, partition, consumer_offset, processed_at)
                values (?, ?, ?, ?, ?::timestamptz)
                on conflict (event_id) do nothing
                """;
        OffsetDateTime ts = processedAt.atOffset(ZoneOffset.UTC);
        int updated = dsl.resultQuery(sql, eventId, topic, partition, consumerOffset, ts).execute();
        return updated > 0;
    }
}
