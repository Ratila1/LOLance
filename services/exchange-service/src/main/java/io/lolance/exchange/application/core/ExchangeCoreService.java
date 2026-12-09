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
        if (ticker == null || !ticker.matches("^[A-Z0-9]{2,8}$")) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION", "Ticker must match ^[A-Z0-9]{2,8}$");
        }
        if (initialPriceMinor <= 0 || totalShares <= 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION", "Price and totalShares must be positive");
        }
        instrumentRepository.findByTicker(ticker).ifPresent(existing -> {
            throw new ApiException(HttpStatus.CONFLICT, "INSTRUMENT_EXISTS", "Instrument already exists: " + ticker);
        });

        Instrument instrument = new Instrument(
                ticker,
                memeId,
                InstrumentStatus.TRADING,
                initialPriceMinor,
                totalShares,
                Instant.now()
        );
        instrumentRepository.insert(instrument);

        // Bootstrap market maker inventory for the listed meme.
        Position mmPosition = new Position(marketMakerPlayerId, ticker, totalShares, 0L, initialPriceMinor);
        positionRepository.upsert(mmPosition);
        return instrument;
    }

    @Transactional(readOnly = true)
    public Instrument getInstrument(String ticker) {
        return instrumentRepository.findByTicker(ticker)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "UNKNOWN_TICKER", "Unknown ticker: " + ticker));
    }

    @Transactional
    public void reserveBuyFunds(UUID playerId, long amountMinor) {
        requirePositive(amountMinor, "amount");
        Account account = accountRepository.findByPlayerIdForUpdate(playerId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ACCOUNT_NOT_FOUND", "Account not found"));
        long available = account.availableMinor();
        if (available < amountMinor) {
            throw new ApiException(HttpStatus.CONFLICT, "INSUFFICIENT_FUNDS", "Not enough funds");
        }
        accountRepository.updateBalance(playerId, account.balanceMinor(), account.reservedMinor() + amountMinor);
    }

    @Transactional
    public void releaseBuyFunds(UUID playerId, long amountMinor) {
        requirePositive(amountMinor, "amount");
        Account account = accountRepository.findByPlayerIdForUpdate(playerId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ACCOUNT_NOT_FOUND", "Account not found"));
        long newReserved = account.reservedMinor() - amountMinor;
        if (newReserved < 0) {
            throw new ApiException(HttpStatus.CONFLICT, "INVALID_RESERVE_RELEASE", "Reserved balance would become negative");
        }
        accountRepository.updateBalance(playerId, account.balanceMinor(), newReserved);
    }

    @Transactional
    public void reserveSellShares(UUID playerId, String ticker, long quantity) {
        requirePositive(quantity, "quantity");
        Position position = positionRepository.findForUpdate(playerId, ticker)
                .orElseThrow(() -> new ApiException(HttpStatus.CONFLICT, "INSUFFICIENT_SHARES", "Position not found"));
        long available = position.availableQuantity();
        if (available < quantity) {
            throw new ApiException(HttpStatus.CONFLICT, "INSUFFICIENT_SHARES", "Not enough shares");
        }
        positionRepository.upsert(new Position(
                playerId, ticker, position.quantity(), position.reservedQuantity() + quantity, position.avgPriceMinor()
        ));
    }

    @Transactional
    public void releaseSellShares(UUID playerId, String ticker, long quantity) {
        requirePositive(quantity, "quantity");
        Position position = positionRepository.findForUpdate(playerId, ticker)
                .orElseThrow(() -> new ApiException(HttpStatus.CONFLICT, "INSUFFICIENT_SHARES", "Position not found"));
        long newReserved = position.reservedQuantity() - quantity;
        if (newReserved < 0) {
            throw new ApiException(HttpStatus.CONFLICT, "INVALID_RESERVE_RELEASE", "Reserved shares would become negative");
        }
        positionRepository.upsert(new Position(
                playerId, ticker, position.quantity(), newReserved, position.avgPriceMinor()
        ));
    }

    /**
     * Applies a matched trade. Must be called inside a transaction by the matching engine.
     * buyerReservedReleaseMinor - how much reserved BUY funds to release for this fill (can be > cost when
     * execution price is better than limit; remainder stays reserved or is released by caller).
     */
    @Transactional
    public void applyTrade(String ticker, UUID buyerId, UUID sellerId, long quantity, long priceMinor,
                           long buyerReservedReleaseMinor) {
        requirePositive(quantity, "quantity");
        requirePositive(priceMinor, "price");
        requirePositive(buyerReservedReleaseMinor, "buyerReservedReleaseMinor");
        if (buyerId.equals(sellerId)) {
            throw new ApiException(HttpStatus.CONFLICT, "SELF_TRADE", "Self-trade is not allowed");
        }
        Instrument instrument = getInstrument(ticker);
        if (instrument.status() != InstrumentStatus.TRADING) {
            throw new ApiException(HttpStatus.CONFLICT, "INSTRUMENT_DELISTED", "Instrument is delisted");
        }

        long cost = Math.multiplyExact(quantity, priceMinor);
        if (buyerReservedReleaseMinor < cost) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION", "buyerReservedReleaseMinor must be >= trade cost");
        }

        Account buyer = accountRepository.findByPlayerIdForUpdate(buyerId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ACCOUNT_NOT_FOUND", "Buyer account not found"));
        Account seller = accountRepository.findByPlayerIdForUpdate(sellerId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ACCOUNT_NOT_FOUND", "Seller account not found"));

        if (buyer.reservedMinor() < buyerReservedReleaseMinor || buyer.balanceMinor() < cost) {
            throw new ApiException(HttpStatus.CONFLICT, "INSUFFICIENT_FUNDS", "Buyer has insufficient funds/reserve");
        }
        accountRepository.updateBalance(buyerId, buyer.balanceMinor() - cost, buyer.reservedMinor() - buyerReservedReleaseMinor);

        // Seller receives funds.
        accountRepository.updateBalance(sellerId, seller.balanceMinor() + cost, seller.reservedMinor());

        // Seller position: reduce quantity and reserved quantity.
        Position sellerPos = positionRepository.findForUpdate(sellerId, ticker)
                .orElseThrow(() -> new ApiException(HttpStatus.CONFLICT, "INSUFFICIENT_SHARES", "Seller position not found"));
        if (sellerPos.reservedQuantity() < quantity || sellerPos.quantity() < quantity) {
            throw new ApiException(HttpStatus.CONFLICT, "INSUFFICIENT_SHARES", "Seller has insufficient reserved shares");
        }
        positionRepository.upsert(new Position(
                sellerId, ticker,
                sellerPos.quantity() - quantity,
                sellerPos.reservedQuantity() - quantity,
                sellerPos.avgPriceMinor()
        ));

        // Buyer position: increase quantity, recalculate weighted average.
        Position buyerPos = positionRepository.findForUpdate(buyerId, ticker)
                .orElse(new Position(buyerId, ticker, 0L, 0L, 0L));
        long newQty = Math.addExact(buyerPos.quantity(), quantity);
        long newAvg = newQty == 0 ? 0L
                : Math.addExact(Math.multiplyExact(buyerPos.quantity(), buyerPos.avgPriceMinor()),
                Math.multiplyExact(quantity, priceMinor)) / newQty;
        positionRepository.upsert(new Position(buyerId, ticker, newQty, buyerPos.reservedQuantity(), newAvg));

        instrumentRepository.updateLastPrice(ticker, priceMinor);
    }

    private void requirePositive(long value, String name) {
        if (value <= 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION", name + " must be positive");
        }
    }
}
