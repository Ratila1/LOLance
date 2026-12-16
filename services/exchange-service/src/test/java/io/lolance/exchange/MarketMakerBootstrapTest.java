package io.lolance.exchange;

import io.lolance.exchange.application.core.MemeEventService;
import io.lolance.exchange.domain.enums.PlayerStatus;
import io.lolance.exchange.domain.model.Account;
import io.lolance.exchange.domain.model.Player;
import io.lolance.exchange.infrastructure.messaging.MemeListedEvent;
import io.lolance.exchange.infrastructure.persistence.AccountRepository;
import io.lolance.exchange.infrastructure.persistence.PlayerRepository;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;
import java.util.List;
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
class MarketMakerBootstrapTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @Autowired
    MemeEventService memeEventService;

    @Autowired
    PlayerRepository playerRepository;

    @Autowired
    AccountRepository accountRepository;

    @Autowired
    DSLContext dsl;

    @Test
    void bootstrap_createsExactlyOneMarketMakerWithInitialBalanceAndApiKey() {
        long count = countPlayers("MARKET_MAKER");
        assertThat(count).isEqualTo(1L);

        UUID mmId = findMarketMakerPlayerId();
        Account account = accountRepository.findByPlayerId(mmId).orElseThrow();
        assertThat(account.balanceMinor()).isEqualTo(100_000_000L);
        assertThat(account.reservedMinor()).isEqualTo(0L);

        var apiKeyRow = dsl.fetchOne("select count(*) from api_keys where player_id = ?", mmId);
        assertThat(apiKeyRow.getValue(0, Long.class)).isEqualTo(1L);
    }

    @Test
    void rebootstrap_keepsSingleMM_andDoesNotResetBalance() {
        UUID mmId = findMarketMakerPlayerId();
        accountRepository.updateBalance(mmId, 12345L, 0L);

        memeEventService.ensureMarketMakerPlayer();
        memeEventService.ensureMarketMakerPlayer();

        assertThat(countPlayers("MARKET_MAKER")).isEqualTo(1L);
        Account account = accountRepository.findByPlayerId(mmId).orElseThrow();
        assertThat(account.balanceMinor()).isEqualTo(12345L);
    }

    @Test
    void listingAfterBootstrap_assignsPositionsToBootstrapMarketMaker() {
        MemeListedEvent event = listed("MBBOOT" + UUID.randomUUID().toString().replace("-", "").substring(0, 4).toUpperCase(),
                UUID.randomUUID());
        memeEventService.handleMemeListed(event);

        UUID mmId = findMarketMakerPlayerId();
        var row = dsl.fetchOne("select quantity from positions where player_id = ? and ticker = ?",
                mmId, event.ticker());
        assertThat(row).isNotNull();
        assertThat(row.getValue(0, Long.class)).isEqualTo(event.totalShares());
    }

    private long countPlayers(String kind) {
        var row = dsl.fetchOne("select count(*) from players where kind = ?", kind);
        return row.getValue(0, Long.class);
    }

    private UUID findMarketMakerPlayerId() {
        var row = dsl.fetchOne("select id from players where kind = 'MARKET_MAKER' limit 1");
        return row.getValue(0, UUID.class);
    }

    private MemeListedEvent listed(String ticker, UUID memeId) {
        return new MemeListedEvent(UUID.randomUUID(), Instant.now().toString(), 1,
                memeId, ticker, "t", null, List.of(), 100L, 500L);
    }
}
