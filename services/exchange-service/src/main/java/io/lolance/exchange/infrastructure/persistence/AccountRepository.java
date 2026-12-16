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

    public List<Account> findPage(int limit, int offset) {
        return dsl.selectFrom(ACCOUNTS)
                .orderBy(ACCOUNTS.PLAYER_ID.asc())
                .limit(limit)
                .offset(offset)
                .fetch(r -> new Account(r.getPlayerId(), r.getBalanceMinor(), r.getReservedMinor()));
    }

    public long count() {
        Long n = dsl.selectCount().from(ACCOUNTS).fetchOne(0, Long.class);
        return n == null ? 0L : n;
    }

    /**
     * One joined reconcile page (accounts LEFT JOIN players): replaces N+1
     * per-row player lookups. Missing-player rows surface with null name/kind
     * so the caller can skip+log instead of aborting the whole listing.
     */
    public List<ReconcileRow> findReconcilePage(int limit, int offset) {
        String sql = """
                select a.player_id as player_id, p.display_name as display_name, p.kind as kind,
                       a.balance_minor as balance_minor, a.reserved_minor as reserved_minor
                from accounts a
                left join players p on p.id = a.player_id
                order by a.player_id asc
                limit ? offset ?
                """;
        return dsl.resultQuery(sql, limit, offset).fetch(r -> new ReconcileRow(
                r.get("player_id", UUID.class),
                r.get("display_name", String.class),
                r.get("kind", String.class),
                ((Number) r.get("balance_minor")).longValue(),
                ((Number) r.get("reserved_minor")).longValue()
        ));
    }

    public record ReconcileRow(UUID playerId, String displayName, String kind,
                               long balanceMinor, long reservedMinor) {}
}
