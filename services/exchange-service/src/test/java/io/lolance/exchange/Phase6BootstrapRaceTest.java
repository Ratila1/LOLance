package io.lolance.exchange;

import io.lolance.exchange.api.error.ApiException;
import io.lolance.exchange.application.core.ExchangeCoreService;
import io.lolance.exchange.application.core.MemeEventService;
import io.lolance.exchange.domain.enums.PlayerKind;
import io.lolance.exchange.domain.enums.PlayerStatus;
import io.lolance.exchange.domain.model.Player;
import io.lolance.exchange.infrastructure.messaging.MemeListedEvent;
import io.lolance.exchange.infrastructure.persistence.PlayerRepository;
import io.lolance.exchange.infrastructure.persistence.PositionRepository;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Phase 6: parallel first listings must create exactly one MARKET_MAKER singleton,
 * and duplicate instrument registration must be idempotent (same params) or 409.
 * Boots the full context + Flyway (V6/V7 apply here).
 */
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
class Phase6BootstrapRaceTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @Autowired
    MemeEventService memeEventService;

    @Autowired
    ExchangeCoreService exchangeCoreService;

    @Autowired
    PlayerRepository playerRepository;

    @Autowired
    PositionRepository positionRepository;

    @Autowired
    DSLContext dsl;

    @Test
    void parallelListings_createExactlyOneMarketMaker() throws Exception {
        long before = countPlayers("MARKET_MAKER");
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 6).toUpperCase();
        MemeListedEvent e1 = listed("RACEA" + suffix, UUID.randomUUID());
        MemeListedEvent e2 = listed("RACEB" + suffix, UUID.randomUUID());

        var exec = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        Future<?> f1 = exec.submit(() -> { start.await(); memeEventService.handleMemeListed(e1); return null; });
        Future<?> f2 = exec.submit(() -> { start.await(); memeEventService.handleMemeListed(e2); return null; });
        start.countDown();
        f1.get();
        f2.get();
        exec.shutdown();

        long after = countPlayers("MARKET_MAKER");
        assertThat(after).isEqualTo(before == 0 ? 1 : before);

        // Sequential double-call of the same event stays idempotent.
        memeEventService.handleMemeListed(e1);
        assertThat(countPlayers("MARKET_MAKER")).isEqualTo(after);
    }

    @Test
    void registerInstrument_duplicateSameParamsIdempotentDifferentMeme409() {
        Instant now = Instant.now();
        UUID mmId = UUID.randomUUID();
        playerRepository.insert(new Player(mmId, "P6 MM", PlayerKind.BOT, PlayerStatus.ACTIVE, null, null, now, now));
        exchangeCoreService.createAccount(mmId, 0L);

        String ticker = "P6REG" + UUID.randomUUID().toString().replace("-", "").substring(0, 3).toUpperCase();
        UUID memeId = UUID.randomUUID();

        var first = exchangeCoreService.registerInstrument(ticker, memeId, 100L, 1000L, mmId);
        var second = exchangeCoreService.registerInstrument(ticker, memeId, 100L, 1000L, mmId);
        assertThat(second.ticker()).isEqualTo(first.ticker());
        assertThat(second.memeId()).isEqualTo(memeId);
        // Position not doubled by the replay.
        assertThat(positionRepository.find(mmId, ticker)).isPresent()
                .get().extracting(p -> p.quantity()).isEqualTo(1000L);

        assertThatThrownBy(() -> exchangeCoreService.registerInstrument(ticker, UUID.randomUUID(), 100L, 1000L, mmId))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).status().value()).isEqualTo(409);
    }

    private long countPlayers(String kind) {
        var row = dsl.fetchOne("select count(*) from players where kind = ?", kind);
        return row.getValue(0, Long.class);
    }

    private MemeListedEvent listed(String ticker, UUID memeId) {
        return new MemeListedEvent(UUID.randomUUID(), Instant.now().toString(), 1,
                memeId, ticker, "t", null, java.util.List.of(), 100L, 500L);
    }
}
