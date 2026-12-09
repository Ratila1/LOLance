package io.lolance.exchange.infrastructure.persistence;

import org.jooq.DSLContext;
import org.springframework.stereotype.Repository;

import java.time.Instant;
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

    public void insert(String token, UUID playerId, Instant expiresAt, Instant createdAt) {
        dsl.insertInto(EMAIL_VERIFICATION_TOKENS)
                .set(EMAIL_VERIFICATION_TOKENS.TOKEN, token)
                .set(EMAIL_VERIFICATION_TOKENS.PLAYER_ID, playerId)
                .set(EMAIL_VERIFICATION_TOKENS.EXPIRES_AT, expiresAt.atOffset(ZoneOffset.UTC))
                .set(EMAIL_VERIFICATION_TOKENS.CREATED_AT, createdAt.atOffset(ZoneOffset.UTC))
                .execute();
    }

    public Optional<TokenRecord> findValid(String token, Instant now) {
        return dsl.selectFrom(EMAIL_VERIFICATION_TOKENS)
                .where(EMAIL_VERIFICATION_TOKENS.TOKEN.eq(token))
                .and(EMAIL_VERIFICATION_TOKENS.USED_AT.isNull())
                .and(EMAIL_VERIFICATION_TOKENS.EXPIRES_AT.gt(now.atOffset(ZoneOffset.UTC)))
                .fetchOptional(r -> new TokenRecord(r.getToken(), r.getPlayerId(), r.getExpiresAt().toInstant(),
                        r.getUsedAt() == null ? null : r.getUsedAt().toInstant()));
    }

    public void markUsed(String token, Instant usedAt) {
        dsl.update(EMAIL_VERIFICATION_TOKENS)
                .set(EMAIL_VERIFICATION_TOKENS.USED_AT, usedAt.atOffset(ZoneOffset.UTC))
                .where(EMAIL_VERIFICATION_TOKENS.TOKEN.eq(token))
                .execute();
    }

    public record TokenRecord(String token, UUID playerId, Instant expiresAt, Instant usedAt) {
    }
}
