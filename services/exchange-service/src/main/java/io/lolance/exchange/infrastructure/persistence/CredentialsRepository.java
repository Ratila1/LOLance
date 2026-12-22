package io.lolance.exchange.infrastructure.persistence;

import org.jooq.DSLContext;
import org.jooq.Record;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import static io.lolance.exchange.infrastructure.jooq.tables.PlayerCredentials.PLAYER_CREDENTIALS;

@Repository
public class CredentialsRepository {
    private final DSLContext dsl;

    public CredentialsRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    public void insert(UUID playerId, String email, String passwordHash, Instant now) {
        dsl.insertInto(PLAYER_CREDENTIALS)
                .set(PLAYER_CREDENTIALS.PLAYER_ID, playerId)
                .set(PLAYER_CREDENTIALS.EMAIL, email)
                .set(PLAYER_CREDENTIALS.PASSWORD_HASH, passwordHash)
                .set(PLAYER_CREDENTIALS.FAILED_LOGIN_COUNT, 0)
                .execute();
    }

    public Optional<CredentialsRecord> findByEmail(String email) {
        return dsl.selectFrom(PLAYER_CREDENTIALS)
                .where(PLAYER_CREDENTIALS.EMAIL.equalIgnoreCase(email))
                .fetchOptional(r -> new CredentialsRecord(
                        r.getPlayerId(),
                        r.getEmail(),
                        r.getPasswordHash(),
                        r.getEmailVerifiedAt() == null ? null : r.getEmailVerifiedAt().toInstant(),
                        r.getFailedLoginCount()
                ));
    }

    public Optional<CredentialsRecord> findByPlayerId(UUID playerId) {
        return dsl.selectFrom(PLAYER_CREDENTIALS)
                .where(PLAYER_CREDENTIALS.PLAYER_ID.eq(playerId))
                .fetchOptional(r -> new CredentialsRecord(
                        r.getPlayerId(),
                        r.getEmail(),
                        r.getPasswordHash(),
                        r.getEmailVerifiedAt() == null ? null : r.getEmailVerifiedAt().toInstant(),
                        r.getFailedLoginCount()
                ));
    }

    public void markEmailVerified(UUID playerId, Instant when) {
        dsl.update(PLAYER_CREDENTIALS)
                .set(PLAYER_CREDENTIALS.EMAIL_VERIFIED_AT, when.atOffset(ZoneOffset.UTC))
                .where(PLAYER_CREDENTIALS.PLAYER_ID.eq(playerId))
                .execute();
    }

    public void updateLastLogin(UUID playerId, Instant when) {
        dsl.update(PLAYER_CREDENTIALS)
                .set(PLAYER_CREDENTIALS.LAST_LOGIN_AT, when.atOffset(ZoneOffset.UTC))
                .set(PLAYER_CREDENTIALS.FAILED_LOGIN_COUNT, 0)
                .where(PLAYER_CREDENTIALS.PLAYER_ID.eq(playerId))
                .execute();
        // locked_until is added by V4 migration and not present in generated jOOQ classes.
        dsl.execute("update player_credentials set locked_until = null where player_id = ?", playerId);
    }

    public Instant lockedUntil(UUID playerId) {
        // locked_until is added by V4 migration and not present in generated jOOQ classes.
        var lockedField = DSL.field("locked_until", OffsetDateTime.class);
        OffsetDateTime value = dsl.select(lockedField)
                .from(PLAYER_CREDENTIALS)
                .where(PLAYER_CREDENTIALS.PLAYER_ID.eq(playerId))
                .fetchOne(lockedField);
        return value == null ? null : value.toInstant();
    }

    public void setLockedUntil(UUID playerId, Instant lockedUntil) {
        // locked_until is added by V4 migration and not present in generated jOOQ classes.
        dsl.execute("update player_credentials set locked_until = ?::timestamptz where player_id = ?",
                lockedUntil.atOffset(ZoneOffset.UTC), playerId);
    }

    public int incrementFailedLogin(UUID playerId) {
        Record row = dsl.fetchOne(
                "update player_credentials set failed_login_count = failed_login_count + 1 "
                        + "where player_id = ?::uuid returning failed_login_count",
                playerId);
        return row == null ? 0 : row.get("failed_login_count", Integer.class);
    }

    public record CredentialsRecord(UUID playerId, String email, String passwordHash, Instant emailVerifiedAt,
                                    int failedLoginCount) {
        public boolean emailVerified() {
            return emailVerifiedAt != null;
        }
    }
}
