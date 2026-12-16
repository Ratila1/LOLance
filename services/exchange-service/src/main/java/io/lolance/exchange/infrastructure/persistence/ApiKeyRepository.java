package io.lolance.exchange.infrastructure.persistence;

import io.lolance.exchange.domain.model.ApiKey;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import static io.lolance.exchange.infrastructure.jooq.tables.ApiKeys.API_KEYS;

@Repository
public class ApiKeyRepository {
    private final DSLContext dsl;

    public ApiKeyRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    public void insert(ApiKey apiKey) {
        dsl.insertInto(API_KEYS)
                .set(API_KEYS.KEY_HASH, apiKey.keyHash())
                .set(API_KEYS.KEY_PREFIX, apiKey.keyPrefix())
                .set(API_KEYS.PLAYER_ID, apiKey.playerId())
                .set(API_KEYS.NAME, apiKey.name())
                .set(API_KEYS.CREATED_AT, apiKey.createdAt().atOffset(ZoneOffset.UTC))
                .set(API_KEYS.LAST_USED_AT, apiKey.lastUsedAt() == null ? null : apiKey.lastUsedAt().atOffset(ZoneOffset.UTC))
                .set(API_KEYS.REVOKED, apiKey.revoked())
                .execute();
        if (apiKey.expiresAt() != null) {
            // expires_at is added by V4 migration and not present in generated jOOQ classes.
            dsl.execute("update api_keys set expires_at = ?::timestamptz where key_hash = ?",
                    apiKey.expiresAt().atOffset(ZoneOffset.UTC), apiKey.keyHash());
        }
    }

    public Optional<ApiKey> findActiveByHash(String keyHash) {
        // expires_at is added by V4 migration and not present in generated jOOQ classes.
        var expiresField = DSL.field("expires_at", OffsetDateTime.class);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        return dsl.select(API_KEYS.KEY_HASH, API_KEYS.KEY_PREFIX, API_KEYS.PLAYER_ID, API_KEYS.NAME,
                        API_KEYS.CREATED_AT, API_KEYS.LAST_USED_AT, API_KEYS.REVOKED, expiresField)
                .from(API_KEYS)
                .where(API_KEYS.KEY_HASH.eq(keyHash).and(API_KEYS.REVOKED.isFalse())
                        .and(expiresField.isNull().or(expiresField.gt(now))))
                .fetchOptional(r -> mapForKeyLookup(r, expiresField));
    }

    /**
     * Lookup that ignores revoked/expiry so the authentication filter can report
     * a precise failure reason (bad_key vs revoked vs expired_token).
     */
    public Optional<ApiKey> findByHash(String keyHash) {
        var expiresField = DSL.field("expires_at", OffsetDateTime.class);
        return dsl.select(API_KEYS.KEY_HASH, API_KEYS.KEY_PREFIX, API_KEYS.PLAYER_ID, API_KEYS.NAME,
                        API_KEYS.CREATED_AT, API_KEYS.LAST_USED_AT, API_KEYS.REVOKED, expiresField)
                .from(API_KEYS)
                .where(API_KEYS.KEY_HASH.eq(keyHash))
                .fetchOptional(r -> mapForKeyLookup(r, expiresField));
    }

    private ApiKey mapForKeyLookup(org.jooq.Record r, org.jooq.Field<OffsetDateTime> expiresField) {
        return new ApiKey(
                r.get(API_KEYS.KEY_HASH),
                r.get(API_KEYS.KEY_PREFIX),
                r.get(API_KEYS.PLAYER_ID),
                r.get(API_KEYS.NAME),
                r.get(API_KEYS.CREATED_AT).toInstant(),
                r.get(API_KEYS.LAST_USED_AT) == null ? null : r.get(API_KEYS.LAST_USED_AT).toInstant(),
                r.get(expiresField) == null ? null : r.get(expiresField).toInstant(),
                r.get(API_KEYS.REVOKED)
        );
    }

    public void markUsed(String keyHash, Instant usedAt) {
        dsl.update(API_KEYS)
                .set(API_KEYS.LAST_USED_AT, usedAt.atOffset(ZoneOffset.UTC))
                .where(API_KEYS.KEY_HASH.eq(keyHash))
                .execute();
    }

    public int revokeAllByPlayerId(UUID playerId) {
        return dsl.update(API_KEYS)
                .set(API_KEYS.REVOKED, true)
                .where(API_KEYS.PLAYER_ID.eq(playerId).and(API_KEYS.REVOKED.isFalse()))
                .execute();
    }
}
