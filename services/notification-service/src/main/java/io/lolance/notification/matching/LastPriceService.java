package io.lolance.notification.matching;

import org.jooq.DSLContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.OptionalLong;

import static io.lolance.notification.db.Tables.LAST_PRICES;

@Service
public class LastPriceService {

    private final DSLContext dsl;

    public LastPriceService(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Transactional
    public OptionalLong prevAndSet(String ticker, long priceMinor) {
        // Try to insert first - if 1 row inserted, this is the first trade
        int inserted = dsl.insertInto(LAST_PRICES)
                .columns(LAST_PRICES.TICKER, LAST_PRICES.PRICE_MINOR)
                .values(ticker, priceMinor)
                .onConflict(LAST_PRICES.TICKER)
                .doNothing()
                .execute();

        if (inserted == 1) {
            return OptionalLong.empty(); // First trade for this ticker
        }

        // Not first trade - read current price with FOR UPDATE, then update
        var record = dsl.select(LAST_PRICES.PRICE_MINOR)
                .from(LAST_PRICES)
                .where(LAST_PRICES.TICKER.eq(ticker))
                .forUpdate()
                .fetchOne();

        if (record == null) {
            return OptionalLong.empty();
        }

        long prevPrice = record.get(LAST_PRICES.PRICE_MINOR);

        dsl.update(LAST_PRICES)
                .set(LAST_PRICES.PRICE_MINOR, priceMinor)
                .set(LAST_PRICES.UPDATED_AT, Instant.now())
                .where(LAST_PRICES.TICKER.eq(ticker))
                .execute();

        return OptionalLong.of(prevPrice);
    }
}