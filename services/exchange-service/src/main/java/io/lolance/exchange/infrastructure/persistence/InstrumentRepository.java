package io.lolance.exchange.infrastructure.persistence;

import io.lolance.exchange.domain.enums.InstrumentStatus;
import io.lolance.exchange.domain.model.Instrument;
import org.jooq.DSLContext;
import org.springframework.stereotype.Repository;

import java.time.ZoneOffset;
import java.util.List;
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
                .set(INSTRUMENTS.INITIAL_PRICE_MINOR, instrument.initialPriceMinor())
                .set(INSTRUMENTS.TOTAL_SHARES, instrument.totalShares())
                .set(INSTRUMENTS.LISTED_AT, instrument.listedAt().atOffset(ZoneOffset.UTC))
                .execute();
    }

    /**
     * Race-safe insert on the ticker PK: returns true iff this call inserted the row.
     * A concurrent duplicate listing loses with {@code false} instead of a unique
     * violation that would abort the caller's transaction (Phase 6).
     */
    public boolean insertIfAbsent(Instrument instrument) {
        int inserted = dsl.insertInto(INSTRUMENTS)
                .set(INSTRUMENTS.TICKER, instrument.ticker())
                .set(INSTRUMENTS.MEME_ID, instrument.memeId())
                .set(INSTRUMENTS.STATUS, instrument.status().name())
                .set(INSTRUMENTS.LAST_PRICE_MINOR, instrument.lastPriceMinor())
                .set(INSTRUMENTS.INITIAL_PRICE_MINOR, instrument.initialPriceMinor())
                .set(INSTRUMENTS.TOTAL_SHARES, instrument.totalShares())
                .set(INSTRUMENTS.LISTED_AT, instrument.listedAt().atOffset(ZoneOffset.UTC))
                .onConflict(INSTRUMENTS.TICKER)
                .doNothing()
                .execute();
        return inserted > 0;
    }

    public Optional<Instrument> findByTicker(String ticker) {
        return dsl.selectFrom(INSTRUMENTS)
                .where(INSTRUMENTS.TICKER.eq(ticker))
                .fetchOptional(this::map);
    }

    public Optional<Instrument> findByMemeId(UUID memeId) {
        return dsl.selectFrom(INSTRUMENTS)
                .where(INSTRUMENTS.MEME_ID.eq(memeId))
                .fetchOptional(this::map);
    }

    public void updateLastPrice(String ticker, long lastPriceMinor) {
        dsl.update(INSTRUMENTS)
                .set(INSTRUMENTS.LAST_PRICE_MINOR, lastPriceMinor)
                .where(INSTRUMENTS.TICKER.eq(ticker))
                .execute();
    }

    public void updateStatus(String ticker, InstrumentStatus status) {
        dsl.update(INSTRUMENTS)
                .set(INSTRUMENTS.STATUS, status.name())
                .where(INSTRUMENTS.TICKER.eq(ticker))
                .execute();
    }

    public List<Instrument> findAll() {
        return dsl.selectFrom(INSTRUMENTS)
                .orderBy(INSTRUMENTS.TICKER.asc())
                .fetch(this::map);
    }

    public List<Instrument> findPage(int page, int size) {
        int safePage = Math.max(page, 0);
        int safeSize = Math.min(Math.max(size, 1), 100);
        return dsl.selectFrom(INSTRUMENTS)
                .orderBy(INSTRUMENTS.TICKER.asc())
                .limit(safeSize)
                .offset((long) safePage * safeSize)
                .fetch(this::map);
    }

    public long count() {
        return dsl.selectCount().from(INSTRUMENTS).fetchOne().value1();
    }

    public List<Instrument> findByStatus(InstrumentStatus status) {
        return dsl.selectFrom(INSTRUMENTS)
                .where(INSTRUMENTS.STATUS.eq(status.name()))
                .orderBy(INSTRUMENTS.TICKER.asc())
                .fetch(this::map);
    }

    public Optional<Instrument> findByTickerForUpdate(String ticker) {
        return dsl.selectFrom(INSTRUMENTS)
                .where(INSTRUMENTS.TICKER.eq(ticker))
                .forUpdate()
                .fetchOptional(this::map);
    }

    private Instrument map(org.jooq.Record r) {
        return new Instrument(
                r.get(INSTRUMENTS.TICKER),
                r.get(INSTRUMENTS.MEME_ID),
                InstrumentStatus.valueOf(r.get(INSTRUMENTS.STATUS)),
                r.get(INSTRUMENTS.LAST_PRICE_MINOR),
                r.get(INSTRUMENTS.TOTAL_SHARES),
                r.get(INSTRUMENTS.LISTED_AT).toInstant(),
                r.get(INSTRUMENTS.INITIAL_PRICE_MINOR)
        );
    }
}
