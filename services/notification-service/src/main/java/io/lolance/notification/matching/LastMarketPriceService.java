package io.lolance.notification.matching;

import org.jooq.DSLContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.OptionalLong;

import static io.lolance.notification.db.Tables.LAST_MARKET_PRICES;

@Service
public class LastMarketPriceService {

    public record PriceUpdate(OptionalLong prevPrice, boolean changed) {}

    private final DSLContext dsl;

    public LastMarketPriceService(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Transactional
    public PriceUpdate prevAndSet(String ticker, long priceMinor) {
        int inserted = dsl.insertInto(LAST_MARKET_PRICES)
                .columns(LAST_MARKET_PRICES.TICKER, LAST_MARKET_PRICES.PRICE_MINOR)
                .values(ticker, priceMinor)
                .onConflict(LAST_MARKET_PRICES.TICKER)
                .doNothing()
                .execute();

        if (inserted == 1) {
            return new PriceUpdate(OptionalLong.empty(), false);
        }

        var record = dsl.select(LAST_MARKET_PRICES.PRICE_MINOR)
                .from(LAST_MARKET_PRICES)
                .where(LAST_MARKET_PRICES.TICKER.eq(ticker))
                .forUpdate()
                .fetchOne();

        if (record == null) {
            return new PriceUpdate(OptionalLong.empty(), false);
        }

        long prevPrice = record.get(LAST_MARKET_PRICES.PRICE_MINOR);
        if (prevPrice == priceMinor) {
            return new PriceUpdate(OptionalLong.of(prevPrice), false);
        }

        dsl.update(LAST_MARKET_PRICES)
                .set(LAST_MARKET_PRICES.PRICE_MINOR, priceMinor)
                .set(LAST_MARKET_PRICES.UPDATED_AT, Instant.now())
                .where(LAST_MARKET_PRICES.TICKER.eq(ticker))
                .execute();

        return new PriceUpdate(OptionalLong.of(prevPrice), true);
    }
}
