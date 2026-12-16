package io.lolance.exchange;

import io.lolance.exchange.api.dto.ExchangeDtos;
import io.lolance.exchange.application.core.ExchangeCoreService;
import io.lolance.exchange.application.core.MemeEventService;
import io.lolance.exchange.application.core.TradingService;
import io.lolance.exchange.domain.enums.OrderSide;
import io.lolance.exchange.domain.enums.OrderType;
import io.lolance.exchange.domain.enums.PlayerKind;
import io.lolance.exchange.domain.enums.PlayerStatus;
import io.lolance.exchange.domain.model.Player;
import io.lolance.exchange.infrastructure.persistence.AccountRepository;
import io.lolance.exchange.infrastructure.persistence.IdempotencyKeyCleanupScheduler;
import io.lolance.exchange.infrastructure.persistence.IdempotencyKeyRepository;
import io.lolance.exchange.infrastructure.persistence.PlayerRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.MeterRegistry;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "exchange.security.admin-token=test-admin-token-test-token-1234567890",
                "exchange.security.internal-token=test-internal-token-test-token-123456789",
                "exchange.security.jwt.secret=test-secret-test-secret-test-secret-32",
                "exchange.security.jwt.issuer=test-issuer",
                "exchange.security.jwt.ttl-seconds=3600",
                "exchange.security.api-key-env=test",
                "exchange.mail.base-url=http://localhost:8081",
                "exchange.bootstrap.initial-balance-minor=1000000",
                "spring.mail.host=localhost",
                "spring.mail.port=1025"
        })
class IdempotencyKeyCleanupTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @Autowired
    TradingService tradingService;

    @Autowired
    IdempotencyKeyRepository idempotencyKeyRepository;

    @Autowired
    IdempotencyKeyCleanupScheduler cleanupScheduler;

    @Autowired
    ExchangeCoreService exchangeCoreService;

    @Autowired
    AccountRepository accountRepository;

    @Autowired
    PlayerRepository playerRepository;

    @Autowired
    MeterRegistry meterRegistry;

    @Autowired
    DSLContext dsl;

    @Test
    void cleanupDeletesOnlyKeysOlderThanTtlAndReplayAfterCleanupCreatesNewOrder() {
        // Seed a buyer with funds and an instrument.
        UUID mmId = findMarketMakerPlayerId();
        String ticker = "IDC" + UUID.randomUUID().toString().replace("-", "").substring(0, 4).toUpperCase();
        UUID memeId = UUID.randomUUID();
        exchangeCoreService.registerInstrument(ticker, memeId, 100L, 1000L, mmId);

        UUID buyerId = UUID.randomUUID();
        Instant now = Instant.now();
        playerRepository.insert(new Player(buyerId, "TTL Buyer", PlayerKind.HUMAN,
                PlayerStatus.ACTIVE, null, null, now, now));
        accountRepository.insert(buyerId, 1000L, 0L);

        ExchangeDtos.PlaceOrderRequest request = new ExchangeDtos.PlaceOrderRequest(ticker, OrderSide.BUY, OrderType.LIMIT, 1, 100L);

        var first = tradingService.placeOrder(buyerId, "ttl-key-old", request);
        assertThat(first.replayed()).isFalse();
        assertThat(idempotencyKeyRepository.find(buyerId, "ttl-key-old")).isPresent();

        var second = tradingService.placeOrder(buyerId, "ttl-key-new", request);
        assertThat(second.replayed()).isFalse();
        assertThat(idempotencyKeyRepository.find(buyerId, "ttl-key-new")).isPresent();

        dsl.execute("update idempotency_keys set created_at = ?::timestamptz where player_id = ? and key = ?",
                OffsetDateTime.now().minus(Duration.ofHours(25)), buyerId, "ttl-key-old");

        cleanupScheduler.cleanupIdempotencyKeys();

        assertThat(idempotencyKeyRepository.find(buyerId, "ttl-key-old")).isEmpty();
        assertThat(idempotencyKeyRepository.find(buyerId, "ttl-key-new")).isPresent();

        Counter counter = meterRegistry.find("exchange_idempotency_keys_expired_total").counter();
        assertThat(counter).isNotNull();
        assertThat(counter.count()).isEqualTo(1L);

        var replayAfterCleanup = tradingService.placeOrder(buyerId, "ttl-key-old", request);
        assertThat(replayAfterCleanup.replayed()).isFalse();
        assertThat(replayAfterCleanup.order().orderId()).isNotEqualTo(first.order().orderId());
    }

    private UUID findMarketMakerPlayerId() {
        var row = dsl.fetchOne("select id from players where kind = 'MARKET_MAKER' limit 1");
        return row.getValue(0, UUID.class);
    }
}
