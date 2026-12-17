package io.lolance.exchange.application.core;

import io.lolance.exchange.api.error.ApiException;
import io.lolance.exchange.domain.enums.InstrumentStatus;
import io.lolance.exchange.domain.model.Account;
import io.lolance.exchange.domain.model.Instrument;
import io.lolance.exchange.domain.model.Position;
import io.lolance.exchange.infrastructure.persistence.AccountRepository;
import io.lolance.exchange.infrastructure.persistence.InstrumentRepository;
import io.lolance.exchange.infrastructure.persistence.PositionRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

@Service
public class ExchangeCoreService {
    private final AccountRepository accountRepository;
    private final InstrumentRepository instrumentRepository;
    private final PositionRepository positionRepository;

    public ExchangeCoreService(AccountRepository accountRepository,
                               InstrumentRepository instrumentRepository,
                               PositionRepository positionRepository) {
        this.accountRepository = accountRepository;
        this.instrumentRepository = instrumentRepository;
        this.positionRepository = positionRepository;
    }

    @Transactional
    public void createAccount(UUID playerId, long initialBalanceMinor) {
        if (initialBalanceMinor < 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION", "initial balance must be >= 0");
        }
        accountRepository.insert(playerId, initialBalanceMinor, 0L);
    }

    @Transactional(readOnly = true)
    public Account getAccount(UUID playerId) {
        return accountRepository.findByPlayerId(playerId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ACCOUNT_NOT_FOUND", "Account not found"));
    }

    @Transactional
    public Instrument registerInstrument(String ticker, UUID memeId, long initialPriceMinor, long totalShares,
                                         UUID marketMakerPlayerId) {
        if (ticker == null || !ticker.matches("^[A-Z0-9][A-Z0-9-]{1,15}$")) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION", "Ticker must match ^[A-Z0-9][A-Z0-9-]{1,15}$");
        }
        if (initialPriceMinor <= 0 || totalShares <= 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION", "Price and totalShares must be positive");
        }
        Instrument instrument = new Instrument(
                ticker,
                memeId,
                InstrumentStatus.TRADING,
                initialPriceMinor,
                totalShares,
                Instant.now(),
                initialPriceMinor
        );
        // Race-safe: ON CONFLICT (ticker) DO NOTHING -- a concurrent registration of the
        // same ticker loses with false instead of aborting this transaction (Phase 6).
        if (!instrumentRepository.insertIfAbsent(instrument)) {
            Instrument existing = instrumentRepository.findByTicker(ticker)
                    .orElseThrow(() -> new ApiException(HttpStatus.CONFLICT, "INSTRUMENT_EXISTS",
                            "Instrument already exists: " + ticker));
            boolean compatible = java.util.Objects.equals(existing.memeId(), memeId)
                    && existing.totalShares() == totalShares
                    && existing.initialPriceMinor() == initialPriceMinor;
            if (!compatible) {
                throw new ApiException(HttpStatus.CONFLICT, "INSTRUMENT_EXISTS", "Instrument already exists: " + ticker);
            }
            // Idempotent replay of the same registration: no duplicate MM position upsert.
            return existing;
        }

        // Bootstrap market maker inventory for the listed meme (costMinor component).
        Position mmPosition = new Position(marketMakerPlayerId, ticker, totalShares, 0L,
                Math.multiplyExact(totalShares, initialPriceMinor));
        positionRepository.upsert(mmPosition);
        return instrument;
    }

    @Transactional(readOnly = true)
    public Instrument getInstrument(String ticker) {
        return instrumentRepository.findByTicker(ticker)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "UNKNOWN_TICKER", "Unknown ticker: " + ticker));
    }

}
