package io.lolance.exchange.infrastructure.persistence;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.stereotype.Repository;

@Repository
public class RefreshTokenRepository {
    private final DSLContext dsl;

    public RefreshTokenRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    public void insert(String tokenHash, UUID playerId, Instant expiresAt, Instant createdAt) {
        dsl.fetchOne("""
                insert into refresh_tokens (token_hash, player_id, expires_at, created_at)
                values (?, ?::uuid, ?::timestamptz, ?::timestamptz)
                returning token_hash
                """, tokenHash, playerId, expiresAt.atOffset(ZoneOffset.UTC), createdAt.atOffset(ZoneOffset.UTC));
    }

    public Optional<UUID> redeem(String tokenHash, Instant now) {
        OffsetDateTime nowUtc = now.atOffset(ZoneOffset.UTC);
        Record row = dsl.fetchOne("""
                update refresh_tokens
                set revoked_at = ?::timestamptz
                where token_hash = ?
                  and revoked_at is null
                  and expires_at > ?::timestamptz
                returning player_id
                """, nowUtc, tokenHash, nowUtc);
        if (row == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(row.getValue(0, UUID.class));
    }

    public void revoke(String tokenHash, Instant now) {
        OffsetDateTime nowUtc = now.atOffset(ZoneOffset.UTC);
        dsl.fetchOne("""
                update refresh_tokens
                set revoked_at = ?::timestamptz
                where token_hash = ?
                  and revoked_at is null
                returning token_hash
                """, nowUtc, tokenHash);
    }
}
