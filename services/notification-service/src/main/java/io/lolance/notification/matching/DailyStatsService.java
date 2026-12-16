package io.lolance.notification.matching;

import io.lolance.notification.config.NotificationProperties;
import io.lolance.notification.domain.TradeEvent;
import org.jooq.DSLContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;

import static io.lolance.notification.db.Tables.DAILY_STATS;

@Service
public class DailyStatsService {

    private static final UUID SYSTEM_PLAYER_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");

    private final DSLContext dsl;
    private final ZoneId digestZone;

    public DailyStatsService(DSLContext dsl, NotificationProperties props) {
        this.dsl = dsl;
        this.digestZone = props.digest().zone();
    }

    @Transactional
    public void apply(TradeEvent event) {
        LocalDate day = event.occurredAt().atZone(digestZone).toLocalDate();
        long volumeMinor = event.priceMinor() * event.quantity();

        if (event.buyerId() != null && !SYSTEM_PLAYER_ID.equals(event.buyerId())) {
            incrementPlayerStats(day, event.buyerId(), volumeMinor);
        }
        if (event.sellerId() != null
                && !SYSTEM_PLAYER_ID.equals(event.sellerId())
                && !event.sellerId().equals(event.buyerId())) {
            incrementPlayerStats(day, event.sellerId(), volumeMinor);
        }
    }

    private void incrementPlayerStats(LocalDate day, UUID playerId, long volumeMinor) {
        dsl.insertInto(DAILY_STATS)
                .columns(DAILY_STATS.DAY, DAILY_STATS.PLAYER_ID, DAILY_STATS.TRADES_COUNT, DAILY_STATS.VOLUME_MINOR)
                .values(day, playerId, 1, volumeMinor)
                .onConflict(DAILY_STATS.DAY, DAILY_STATS.PLAYER_ID)
                .doUpdate()
                .set(DAILY_STATS.TRADES_COUNT, DAILY_STATS.TRADES_COUNT.add(1))
                .set(DAILY_STATS.VOLUME_MINOR, DAILY_STATS.VOLUME_MINOR.add(volumeMinor))
                .execute();
    }
}
