package io.lolance.exchange.infrastructure.persistence;

import io.lolance.exchange.domain.model.Account;
import org.jooq.DSLContext;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static io.lolance.exchange.infrastructure.jooq.tables.Accounts.ACCOUNTS;

@Repository
public class AccountRepository {
    private final DSLContext dsl;

    public AccountRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    public void insert(UUID playerId, long balanceMinor, long reservedMinor) {
        dsl.insertInto(ACCOUNTS)
                .set(ACCOUNTS.PLAYER_ID, playerId)
                .set(ACCOUNTS.BALANCE_MINOR, balanceMinor)
                .set(ACCOUNTS.RESERVED_MINOR, reservedMinor)
                .execute();
    }

    public Optional<Account> findByPlayerId(UUID playerId) {
        return dsl.selectFrom(ACCOUNTS)
                .where(ACCOUNTS.PLAYER_ID.eq(playerId))
                .fetchOptional(r -> new Account(r.getPlayerId(), r.getBalanceMinor(), r.getReservedMinor()));
    }

    public Optional<Account> findByPlayerIdForUpdate(UUID playerId) {
        return dsl.selectFrom(ACCOUNTS)
                .where(ACCOUNTS.PLAYER_ID.eq(playerId))
                .forUpdate()
                .fetchOptional(r -> new Account(r.getPlayerId(), r.getBalanceMinor(), r.getReservedMinor()));
    }

    public void updateBalance(UUID playerId, long balanceMinor, long reservedMinor) {
        dsl.update(ACCOUNTS)
                .set(ACCOUNTS.BALANCE_MINOR, balanceMinor)
                .set(ACCOUNTS.RESERVED_MINOR, reservedMinor)
                .where(ACCOUNTS.PLAYER_ID.eq(playerId))
                .execute();
    }

    public List<Account> findAll() {
        return dsl.selectFrom(ACCOUNTS)
                .fetch(r -> new Account(r.getPlayerId(), r.getBalanceMinor(), r.getReservedMinor()));
    }
}
