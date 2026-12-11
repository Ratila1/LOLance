package io.lolance.exchange.infrastructure.persistence;

import io.lolance.exchange.domain.model.ApiKey;
import org.jooq.DSLContext;
import org.springframework.stereotype.Repository;

import java.time.Instant;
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
    }

    public Optional<ApiKey> findActiveByHash(String keyHash) {
        return dsl.selectFrom(API_KEYS)
                .where(API_KEYS.KEY_HASH.eq(keyHash).and(API_KEYS.REVOKED.isFalse()))
                .fetchOptional(r -> new ApiKey(
                        r.getKeyHash(),
                        r.getKeyPrefix(),
                        r.getPlayerId(),
                        r.getName(),
                        r.getCreatedAt().toInstant(),
                        r.getLastUsedAt() == null ? null : r.getLastUsedAt().toInstant(),
                        r.getRevoked()
                ));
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
