package io.lolance.notification.matching;

import org.jooq.DSLContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

import static io.lolance.notification.db.Tables.PROCESSED_TRADE_STATS;

@Service
public class ProcessedTradeStatsService {

    private final DSLContext dsl;

    public ProcessedTradeStatsService(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Transactional
    public boolean markIfNew(UUID eventId) {
        int inserted = dsl.insertInto(PROCESSED_TRADE_STATS)
                .columns(PROCESSED_TRADE_STATS.EVENT_ID)
                .values(eventId)
                .onConflict(PROCESSED_TRADE_STATS.EVENT_ID)
                .doNothing()
                .execute();
        return inserted == 1;
    }
}