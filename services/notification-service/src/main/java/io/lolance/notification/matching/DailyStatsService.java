package io.lolance.notification.matching;

import io.lolance.notification.config.NotificationProperties;
import io.lolance.notification.domain.TradeEvent;
import org.jooq.DSLContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.ZoneId;
import java.time.LocalDate;

import static io.lolance.notification.db.Tables.DAILY_STATS;

@Service
public class DailyStatsService {

    private final DSLContext dsl;
    private final ZoneId digestZone;

    public DailyStatsService(DSLContext dsl, NotificationProperties props) {
        this.dsl = dsl;
        this.digestZone = props.digest().zone();
    }

    @Transactional
    public void apply(TradeEvent event) {
        if (event.buyerId().toString().equals("00000000-0000-0000-0000-000000000001")) {
            return; // SYSTEM player excluded
        }

        LocalDate day = event.occurredAt().atZone(digestZone).toLocalDate();
        long volumeMinor = event.priceMinor() * event.quantity();

        dsl.insertInto(DAILY_STATS)
                .columns(DAILY_STATS.TICKER, DAILY_STATS.DAY, DAILY_STATS.VOLUME_MINOR, DAILY_STATS.TRADES_COUNT)
                .values(event.ticker(), day, volumeMinor, 1L)
                .onConflict(DAILY_STATS.TICKER, DAILY_STATS.DAY)
                .doUpdate()
                .set(DAILY_STATS.VOLUME_MINOR, DAILY_STATS.VOLUME_MINOR.add(volumeMinor))
                .set(DAILY_STATS.TRADES_COUNT, DAILY_STATS.TRADES_COUNT.add(1))
                .execute();
    }
}