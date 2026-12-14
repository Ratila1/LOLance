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

    public record TokenRecord(String token, UUID playerId, Instant expiresAt, Instant usedAt) {
    }
}
