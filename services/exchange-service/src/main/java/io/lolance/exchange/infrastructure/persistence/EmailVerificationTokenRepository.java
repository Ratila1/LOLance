package io.lolance.exchange.infrastructure.persistence;

import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import static io.lolance.exchange.infrastructure.jooq.tables.EmailVerificationTokens.EMAIL_VERIFICATION_TOKENS;

@Repository
public class EmailVerificationTokenRepository {
    private final DSLContext dsl;

    public EmailVerificationTokenRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    /**
     * Stores the SHA-256 hex hash of the raw token (never the raw token itself).
     */
    public void insert(String tokenHash, UUID playerId, Instant expiresAt, Instant createdAt) {
        dsl.insertInto(EMAIL_VERIFICATION_TOKENS)
                .set(EMAIL_VERIFICATION_TOKENS.TOKEN, tokenHash)
                .set(EMAIL_VERIFICATION_TOKENS.PLAYER_ID, playerId)
                .set(EMAIL_VERIFICATION_TOKENS.EXPIRES_AT, expiresAt.atOffset(ZoneOffset.UTC))
                .set(EMAIL_VERIFICATION_TOKENS.CREATED_AT, createdAt.atOffset(ZoneOffset.UTC))
                .execute();
    }

    public void invalidateAllForPlayer(UUID playerId, Instant now) {
        dsl.update(EMAIL_VERIFICATION_TOKENS)
                .set(EMAIL_VERIFICATION_TOKENS.USED_AT, now.atOffset(ZoneOffset.UTC))
                .where(EMAIL_VERIFICATION_TOKENS.PLAYER_ID.eq(playerId))
                .and(EMAIL_VERIFICATION_TOKENS.USED_AT.isNull())
                .execute();
    }

    /**
     * Atomically redeems a token hash: a single UPDATE marking it used only if it is still
     * unused and unexpired. Concurrent/double redemption of the same token yields one winner.
     */
    public Optional<UUID> redeem(String tokenHash, Instant now) {
        OffsetDateTime odt = now.atOffset(ZoneOffset.UTC);
        Record row = dsl.fetchOne(
                "update email_verification_tokens set used_at = ?::timestamptz where token = ? and used_at is null and expires_at > ?::timestamptz returning player_id",
                odt, tokenHash, odt);
        if (row == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(row.getValue(0, UUID.class));
    }

    public void insertCode(String rowId, String codeHash, UUID playerId, Instant expiresAt, Instant resendAfter, Instant createdAt) {
        dsl.insertInto(EMAIL_VERIFICATION_TOKENS)
                .set(EMAIL_VERIFICATION_TOKENS.TOKEN, rowId)
                .set(EMAIL_VERIFICATION_TOKENS.CODE_HASH, codeHash)
                .set(EMAIL_VERIFICATION_TOKENS.PLAYER_ID, playerId)
                .set(EMAIL_VERIFICATION_TOKENS.EXPIRES_AT, expiresAt.atOffset(ZoneOffset.UTC))
                .set(EMAIL_VERIFICATION_TOKENS.ATTEMPTS, 0)
                .set(EMAIL_VERIFICATION_TOKENS.RESEND_AFTER, resendAfter.atOffset(ZoneOffset.UTC))
                .set(EMAIL_VERIFICATION_TOKENS.CREATED_AT, createdAt.atOffset(ZoneOffset.UTC))
                .execute();
    }

    public Optional<CodeRecord> findActiveCode(UUID playerId, Instant now) {
        OffsetDateTime odt = now.atOffset(ZoneOffset.UTC);
        Record row = dsl.fetchOne(
                "select token, code_hash, attempts, expires_at, resend_after "
                        + "from email_verification_tokens "
                        + "where player_id = ?::uuid and code_hash is not null and used_at is null and expires_at > ?::timestamptz "
                        + "order by created_at desc limit 1 for update",
                playerId, odt);
        if (row == null) {
            return Optional.empty();
        }
        OffsetDateTime resendAfter = row.get("resend_after", OffsetDateTime.class);
        return Optional.of(new CodeRecord(
                row.get("token", String.class),
                row.get("code_hash", String.class),
                row.get("attempts", Integer.class),
                row.get("expires_at", OffsetDateTime.class).toInstant(),
                resendAfter == null ? null : resendAfter.toInstant()));
    }

    public int incrementAttempts(String rowId, Instant now) {
        Record row = dsl.fetchOne(
                "update email_verification_tokens set attempts = attempts + 1 where token = ? returning attempts",
                rowId);
        return row == null ? 0 : row.get("attempts", Integer.class);
    }

    public void markConsumed(String rowId, Instant now) {
        dsl.update(EMAIL_VERIFICATION_TOKENS)
                .set(EMAIL_VERIFICATION_TOKENS.USED_AT, now.atOffset(ZoneOffset.UTC))
                .where(EMAIL_VERIFICATION_TOKENS.TOKEN.eq(rowId))
                .execute();
    }

    public record CodeRecord(String token, String codeHash, int attempts, Instant expiresAt, Instant resendAfter) {
    }

    public record TokenRecord(String token, UUID playerId, Instant expiresAt, Instant usedAt) {
    }
}
