package io.lolance.exchange.infrastructure.persistence;

import io.lolance.exchange.domain.enums.InstrumentStatus;
import io.lolance.exchange.domain.model.Instrument;
import org.jooq.DSLContext;
import org.springframework.stereotype.Repository;

import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import static io.lolance.exchange.infrastructure.jooq.tables.Instruments.INSTRUMENTS;

@Repository
public class InstrumentRepository {
    private final DSLContext dsl;

    public InstrumentRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    public void insert(Instrument instrument) {
        dsl.insertInto(INSTRUMENTS)
                .set(INSTRUMENTS.TICKER, instrument.ticker())
                .set(INSTRUMENTS.MEME_ID, instrument.memeId())
                .set(INSTRUMENTS.STATUS, instrument.status().name())
                .set(INSTRUMENTS.LAST_PRICE_MINOR, instrument.lastPriceMinor())
                .set(INSTRUMENTS.TOTAL_SHARES, instrument.totalShares())
                .set(INSTRUMENTS.LISTED_AT, instrument.listedAt().atOffset(ZoneOffset.UTC))
                .execute();
    }

    public Optional<Instrument> findByTicker(String ticker) {
        return dsl.selectFrom(INSTRUMENTS)
                .where(INSTRUMENTS.TICKER.eq(ticker))
                .fetchOptional(r -> new Instrument(
                        r.getTicker(),
                        r.getMemeId(),
                        InstrumentStatus.valueOf(r.getStatus()),
                        r.getLastPriceMinor(),
                        r.getTotalShares(),
                        r.getListedAt().toInstant()
                ));
    }

    public void updateLastPrice(String ticker, long lastPriceMinor) {
        dsl.update(INSTRUMENTS)
                .set(INSTRUMENTS.LAST_PRICE_MINOR, lastPriceMinor)
                .where(INSTRUMENTS.TICKER.eq(ticker))
                .execute();
    }
}
