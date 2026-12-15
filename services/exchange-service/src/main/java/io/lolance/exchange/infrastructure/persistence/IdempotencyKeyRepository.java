package io.lolance.exchange.infrastructure.persistence;

import io.lolance.exchange.domain.model.IdempotencyKey;
import org.jooq.DSLContext;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static io.lolance.exchange.infrastructure.jooq.tables.IdempotencyKeys.IDEMPOTENCY_KEYS;

@Repository
public class IdempotencyKeyRepository {
    private final DSLContext dsl;

    public IdempotencyKeyRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    public void insert(IdempotencyKey record) {
        dsl.insertInto(IDEMPOTENCY_KEYS)
                .set(IDEMPOTENCY_KEYS.PLAYER_ID, record.playerId())
                .set(IDEMPOTENCY_KEYS.KEY, record.key())
                .set(IDEMPOTENCY_KEYS.REQUEST_HASH, record.requestHash())
                .set(IDEMPOTENCY_KEYS.ORDER_ID, record.orderId())
                .set(IDEMPOTENCY_KEYS.CREATED_AT, record.createdAt().atOffset(ZoneOffset.UTC))
                .execute();
    }

    public Optional<IdempotencyKey> find(UUID playerId, String key) {
        return dsl.selectFrom(IDEMPOTENCY_KEYS)
                .where(IDEMPOTENCY_KEYS.PLAYER_ID.eq(playerId).and(IDEMPOTENCY_KEYS.KEY.eq(key)))
                .fetchOptional(r -> new IdempotencyKey(
                        r.getPlayerId(),
                        r.getKey(),
                        r.getRequestHash(),
                        r.getOrderId(),
                        r.getCreatedAt().toInstant()
                ));
    }

    public List<IdempotencyKey> findExpired(Instant cutoff, int limit) {
        return dsl.selectFrom(IDEMPOTENCY_KEYS)
                .where(IDEMPOTENCY_KEYS.CREATED_AT.lt(cutoff.atOffset(ZoneOffset.UTC)))
                .orderBy(IDEMPOTENCY_KEYS.CREATED_AT.asc())
                .limit(limit)
                .fetch(r -> new IdempotencyKey(
                        r.getPlayerId(),
                        r.getKey(),
                        r.getRequestHash(),
                        r.getOrderId(),
                        r.getCreatedAt().toInstant()
                ));
    }

    public int deleteExpired(Instant cutoff, int batchSize) {
        List<IdempotencyKey> expired = findExpired(cutoff, batchSize);
        int deleted = 0;
        for (IdempotencyKey record : expired) {
            deleted += dsl.deleteFrom(IDEMPOTENCY_KEYS)
                    .where(IDEMPOTENCY_KEYS.PLAYER_ID.eq(record.playerId())
                            .and(IDEMPOTENCY_KEYS.KEY.eq(record.key())))
                    .execute();
        }
        return deleted;
    }
}
