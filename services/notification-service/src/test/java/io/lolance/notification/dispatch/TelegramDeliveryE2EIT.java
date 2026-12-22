package io.lolance.notification.dispatch;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.lolance.notification.domain.NotificationKind;
import io.lolance.notification.domain.SendNotification;
import io.lolance.notification.domain.SentNotificationStatus;
import io.lolance.notification.support.AbstractIT;
import io.lolance.notification.support.TestAwait;
import io.micrometer.core.instrument.MeterRegistry;
import org.jooq.DSLContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.QueueInformation;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import static io.lolance.notification.db.Tables.SUBSCRIPTIONS;
import static io.lolance.notification.db.Tables.TELEGRAM_LINKS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@AutoConfigureMetrics
@DirtiesContext
class TelegramDeliveryE2EIT extends AbstractIT {

    private static final String SECRET_BOT_TOKEN = "987654321:SECRET_BOT_TOKEN_DO_NOT_LEAK";
    private static final String DLQ_NAME = "notify.e2e.dlq";

    static WireMockServer telegramMock = new WireMockServer(0);

    static {
        telegramMock.start();
    }

    @DynamicPropertySource
    static void e2eProps(DynamicPropertyRegistry registry) {
        registry.add("notification.sender", () -> "telegram");
        registry.add("notification.telegram.base-url", () -> "http://localhost:" + telegramMock.port());
        registry.add("notification.telegram.bot-token", () -> SECRET_BOT_TOKEN);
        registry.add("notification.telegram.circuit-breaker.sliding-window-size", () -> "5");
        registry.add("notification.telegram.circuit-breaker.minimum-number-of-calls", () -> "5");
        registry.add("notification.telegram.circuit-breaker.wait-duration-in-open-state", () -> "30s");
        registry.add("notification.retry.intervals-ms", () -> "150,150,150,150,150");
        registry.add("notification.bus.exchange", () -> "notify.e2e.exchange");
        registry.add("notification.bus.send-queue", () -> "notify.e2e.send");
        registry.add("notification.bus.retry-exchange", () -> "notify.e2e.retry.exchange");
        registry.add("notification.bus.dlq", () -> DLQ_NAME);
        registry.add("notification.bus.digest-delay", () -> "notify.e2e.digest.delay");
        registry.add("spring.kafka.listener.auto-startup", () -> "false");
    }

    @Autowired
    NotificationPublisher publisher;

    @Autowired
    SentNotificationRepository sentRepo;

    @Autowired
    TelegramSender telegramSender;

    @Autowired
    CircuitBreaker telegramCircuitBreaker;

    @Autowired
    RabbitAdmin rabbitAdmin;

    @Autowired
    DSLContext dsl;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    MeterRegistry meterRegistry;

    @BeforeEach
    void setUp() {
        telegramMock.resetAll();
        telegramCircuitBreaker.reset();
        rabbitAdmin.purgeQueue(DLQ_NAME, true);
    }

    @Test
    void five5xxFailuresLandInDlqAndAdminReplayDelivers() throws Exception {
        telegramMock.stubFor(WireMock.post("/bot" + SECRET_BOT_TOKEN + "/sendMessage")
                .willReturn(WireMock.serverError().withBody("{\"ok\":false,\"description\":\"Internal Server Error\"}")));

        String notificationId = "e2e-dlq-" + UUID.randomUUID();
        publisher.publish(new SendNotification(
                notificationId, UUID.randomUUID(), UUID.randomUUID(), 111222333L,
                NotificationKind.PRICE_ALERT, "Hello DLQ", Instant.now(), 0));

        TestAwait.until("notification lands in DLQ with FAILED_PERMANENT", Duration.ofSeconds(20), () -> {
            QueueInformation info = rabbitAdmin.getQueueInfo(DLQ_NAME);
            return info != null && info.getMessageCount() == 1
                    && sentRepo.statusOf(notificationId).map(s -> s == SentNotificationStatus.FAILED_PERMANENT).orElse(false);
        });

        mockMvc.perform(get("/admin/dlq").header("X-Admin-Token", "test-admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.count").value(1))
                .andExpect(jsonPath("$.messages[0].headers.x-attempt").value(5))
                .andExpect(jsonPath("$.messages[0].payload", org.hamcrest.Matchers.containsString("\"chatId\":\"***2333\"")))
                .andExpect(jsonPath("$.messages[0].payload", org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("111222333"))));

        // Telegram recovers & CB resets -> admin replay delivers the message
        telegramCircuitBreaker.reset();
        telegramMock.stubFor(WireMock.post("/bot" + SECRET_BOT_TOKEN + "/sendMessage")
                .willReturn(WireMock.okJson("{\"ok\":true,\"result\":{\"message_id\":777}}")));

        mockMvc.perform(post("/admin/dlq/replay").header("X-Admin-Token", "test-admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.replayedCount").value(1));

        TestAwait.until("replayed notification delivered", Duration.ofSeconds(15),
                () -> sentRepo.statusOf(notificationId).map(s -> s == SentNotificationStatus.SENT).orElse(false));
        var record = sentRepo.findById(notificationId).orElseThrow();
        assertThat(record.getTelegramMessageId()).isEqualTo(777L);
    }

    @Test
    void rateLimit429RetriesAndDelivers() {
        telegramMock.stubFor(WireMock.post("/bot" + SECRET_BOT_TOKEN + "/sendMessage")
                .inScenario("429-recovery")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(WireMock.aResponse()
                        .withStatus(429)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"ok\":false,\"error_code\":429,\"parameters\":{\"retry_after\":1}}"))
                .willSetStateTo("RECOVERED"));

        telegramMock.stubFor(WireMock.post("/bot" + SECRET_BOT_TOKEN + "/sendMessage")
                .inScenario("429-recovery")
                .whenScenarioStateIs("RECOVERED")
                .willReturn(WireMock.okJson("{\"ok\":true,\"result\":{\"message_id\":888}}")));

        double beforeRetries = meterRegistry.counter("notification_retry_total").count();
        String notificationId = "e2e-429-" + UUID.randomUUID();
        publisher.publish(new SendNotification(
                notificationId, UUID.randomUUID(), UUID.randomUUID(), 222333444L,
                NotificationKind.MY_TRADE, "429 test", Instant.now(), 0));

        TestAwait.until("429 notification delivered after retry", Duration.ofSeconds(15),
                () -> sentRepo.statusOf(notificationId).map(s -> s == SentNotificationStatus.SENT).orElse(false));
        assertThat(meterRegistry.counter("notification_retry_total").count()).isGreaterThan(beforeRetries);
        assertThat(sentRepo.findById(notificationId).orElseThrow().getTelegramMessageId()).isEqualTo(888L);
    }

    @Test
    void forbidden403UnlinksChatAndDeactivatesSubscriptionsWithoutRetry() {
        UUID playerId = UUID.randomUUID();
        long chatId = 333444555L;
        seedLinkedPlayerWithSub(playerId, chatId);

        telegramMock.stubFor(WireMock.post("/bot" + SECRET_BOT_TOKEN + "/sendMessage")
                .willReturn(WireMock.aResponse()
                        .withStatus(403)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"ok\":false,\"error_code\":403,\"description\":\"Forbidden: bot was blocked by the user\"}")));

        String notificationId = "e2e-403-" + UUID.randomUUID();
        publisher.publish(new SendNotification(
                notificationId, UUID.randomUUID(), playerId, chatId,
                NotificationKind.NEWS, "Blocked test", Instant.now(), 0));

        TestAwait.until("403 permanently failed and unlinked", Duration.ofSeconds(15),
                () -> sentRepo.statusOf(notificationId).map(s -> s == SentNotificationStatus.FAILED_PERMANENT).orElse(false));

        assertThat(dsl.fetchCount(TELEGRAM_LINKS, TELEGRAM_LINKS.PLAYER_ID.eq(playerId))).isZero();
        assertThat(dsl.fetchCount(SUBSCRIPTIONS,
                SUBSCRIPTIONS.PLAYER_ID.eq(playerId).and(SUBSCRIPTIONS.ACTIVE.isTrue()))).isZero();
        assertThat(rabbitAdmin.getQueueInfo(DLQ_NAME).getMessageCount()).isZero();
    }

    @Test
    void badRequestChatNotFoundUnlinksChatAndDeactivatesSubscriptions() {
        UUID playerId = UUID.randomUUID();
        long chatId = 444555666L;
        seedLinkedPlayerWithSub(playerId, chatId);

        telegramMock.stubFor(WireMock.post("/bot" + SECRET_BOT_TOKEN + "/sendMessage")
                .willReturn(WireMock.aResponse()
                        .withStatus(400)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"ok\":false,\"error_code\":400,\"description\":\"Bad Request: chat not found\"}")));

        String notificationId = "e2e-400-" + UUID.randomUUID();
        publisher.publish(new SendNotification(
                notificationId, UUID.randomUUID(), playerId, chatId,
                NotificationKind.NEWS, "Chat gone", Instant.now(), 0));

        TestAwait.until("400 chat not found permanently failed and unlinked", Duration.ofSeconds(15),
                () -> sentRepo.statusOf(notificationId).map(s -> s == SentNotificationStatus.FAILED_PERMANENT).orElse(false));

        assertThat(dsl.fetchCount(TELEGRAM_LINKS, TELEGRAM_LINKS.PLAYER_ID.eq(playerId))).isZero();
        assertThat(dsl.fetchCount(SUBSCRIPTIONS,
                SUBSCRIPTIONS.PLAYER_ID.eq(playerId).and(SUBSCRIPTIONS.ACTIVE.isTrue()))).isZero();
    }

    @Test
    void circuitBreakerOpensAfter5xxAndShortCircuitsWithoutCallingTelegram() {
        telegramMock.stubFor(WireMock.post("/bot" + SECRET_BOT_TOKEN + "/sendMessage")
                .willReturn(WireMock.serverError().withBody("{\"ok\":false}")));

        for (int i = 0; i < 5; i++) {
            var outcome = telegramSender.send(new SendNotification(
                    "cb-" + i, UUID.randomUUID(), UUID.randomUUID(), 555666777L,
                    NotificationKind.PRICE_ALERT, "CB test", Instant.now(), 0));
            assertThat(outcome).isInstanceOf(NotificationSender.SendOutcome.TemporaryFailure.class);
        }

        assertThat(telegramCircuitBreaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);
        telegramMock.verify(5, WireMock.postRequestedFor(WireMock.urlEqualTo("/bot" + SECRET_BOT_TOKEN + "/sendMessage")));

        double beforeCbMetric = meterRegistry.counter("notification_circuit_breaker_open_total", "service", "telegram").count();
        var shortCircuited = telegramSender.send(new SendNotification(
                "cb-open", UUID.randomUUID(), UUID.randomUUID(), 555666777L,
                NotificationKind.PRICE_ALERT, "CB short-circuit", Instant.now(), 0));

        assertThat(shortCircuited).isInstanceOf(NotificationSender.SendOutcome.TemporaryFailure.class);
        assertThat(meterRegistry.counter("notification_circuit_breaker_open_total", "service", "telegram").count())
                .isEqualTo(beforeCbMetric + 1.0);
        // Must NOT hit Telegram when CB is OPEN
        telegramMock.verify(5, WireMock.postRequestedFor(WireMock.urlEqualTo("/bot" + SECRET_BOT_TOKEN + "/sendMessage")));
    }

    @Test
    void botTokenIsNeverExposedInLogsOrExceptions() {
        Logger rootLogger = (Logger) LoggerFactory.getLogger("io.lolance.notification");
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        rootLogger.addAppender(appender);
        try {
            telegramMock.stubFor(WireMock.post("/bot" + SECRET_BOT_TOKEN + "/sendMessage")
                    .willReturn(WireMock.aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)));

            var outcome = telegramSender.send(new SendNotification(
                    "mask-test", UUID.randomUUID(), UUID.randomUUID(), 999888777L,
                    NotificationKind.PRICE_ALERT, "Mask test", Instant.now(), 0));

            assertThat(outcome).isInstanceOf(NotificationSender.SendOutcome.TemporaryFailure.class);
            var failure = (NotificationSender.SendOutcome.TemporaryFailure) outcome;
            assertThat(failure.cause().getMessage()).doesNotContain(SECRET_BOT_TOKEN);

            for (ILoggingEvent event : appender.list) {
                assertThat(event.getFormattedMessage()).doesNotContain(SECRET_BOT_TOKEN);
                assertThat(event.getFormattedMessage()).doesNotContain("999888777");
            }
        } finally {
            rootLogger.detachAppender(appender);
        }
    }

    private void seedLinkedPlayerWithSub(UUID playerId, long chatId) {
        dsl.insertInto(TELEGRAM_LINKS)
                .columns(TELEGRAM_LINKS.PLAYER_ID, TELEGRAM_LINKS.CHAT_ID)
                .values(playerId, chatId)
                .execute();
        dsl.insertInto(SUBSCRIPTIONS)
                .columns(SUBSCRIPTIONS.ID, SUBSCRIPTIONS.PLAYER_ID, SUBSCRIPTIONS.TYPE, SUBSCRIPTIONS.ACTIVE)
                .values(UUID.randomUUID(), playerId, "NEWS", true)
                .execute();
    }

    @Test
    void nonJson502HtmlResponseRecordsStatusMetricAndReturnsTemporaryFailure() {
        telegramMock.stubFor(WireMock.post("/bot" + SECRET_BOT_TOKEN + "/sendMessage")
                .willReturn(WireMock.aResponse()
                        .withStatus(502)
                        .withHeader("Content-Type", "text/html")
                        .withBody("<html><body>502 Bad Gateway</body></html>")));

        double before502 = meterRegistry.counter("notification_telegram_requests_total", "status", "502").count();
        var outcome = telegramSender.send(new SendNotification(
                "html-502-" + UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 666777888L,
                NotificationKind.PRICE_ALERT, "502 test", Instant.now(), 0));

        assertThat(outcome).isInstanceOf(NotificationSender.SendOutcome.TemporaryFailure.class);
        assertThat(meterRegistry.counter("notification_telegram_requests_total", "status", "502").count())
                .isEqualTo(before502 + 1.0);
    }

    @Test
    void replayOneRejectsUnlinked403NotificationWith409Conflict() throws Exception {
        UUID playerId = UUID.randomUUID();
        long chatId = 777888999L;
        seedLinkedPlayerWithSub(playerId, chatId);

        telegramMock.stubFor(WireMock.post("/bot" + SECRET_BOT_TOKEN + "/sendMessage")
                .willReturn(WireMock.aResponse()
                        .withStatus(403)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"ok\":false,\"error_code\":403,\"description\":\"Forbidden: bot was blocked by the user\"}")));

        String notificationId = "e2e-no-replay-" + UUID.randomUUID();
        publisher.publish(new SendNotification(
                notificationId, UUID.randomUUID(), playerId, chatId,
                NotificationKind.NEWS, "Blocked", Instant.now(), 0));

        TestAwait.until("403 permanently failed with in_dlq=false", Duration.ofSeconds(15),
                () -> sentRepo.findById(notificationId)
                        .map(r -> SentNotificationStatus.FAILED_PERMANENT.name().equals(r.getStatus()) && !r.getInDlq())
                        .orElse(false));

        mockMvc.perform(post("/admin/dlq/{id}/replay", notificationId)
                        .header("X-Admin-Token", "test-admin-token"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONFLICT"));
    }

    @Test
    void replayOnePreservesDigestDayAndRemovesFromDlq() throws Exception {
        UUID playerId = UUID.randomUUID();
        UUID subId = UUID.randomUUID();
        long chatId = 888999000L;
        dsl.insertInto(TELEGRAM_LINKS)
                .columns(TELEGRAM_LINKS.PLAYER_ID, TELEGRAM_LINKS.CHAT_ID)
                .values(playerId, chatId)
                .execute();
        dsl.insertInto(SUBSCRIPTIONS)
                .columns(SUBSCRIPTIONS.ID, SUBSCRIPTIONS.PLAYER_ID, SUBSCRIPTIONS.TYPE, SUBSCRIPTIONS.ACTIVE)
                .values(subId, playerId, "DAILY_DIGEST", true)
                .execute();

        telegramMock.stubFor(WireMock.post("/bot" + SECRET_BOT_TOKEN + "/sendMessage")
                .willReturn(WireMock.serverError().withBody("{\"ok\":false}")));

        String notificationId = "e2e-digest-replay-" + UUID.randomUUID();
        var digestNotification = new SendNotification(
                notificationId, subId, playerId, chatId,
                NotificationKind.DAILY_DIGEST, "Digest text", "2026-12-20", Instant.now(), 0);
        sentRepo.insertPendingIfAbsent(digestNotification);
        publisher.publish(digestNotification);

        TestAwait.until("digest lands in DLQ with digest_day", Duration.ofSeconds(20), () -> {
            QueueInformation info = rabbitAdmin.getQueueInfo(DLQ_NAME);
            return info != null && info.getMessageCount() == 1
                    && sentRepo.findById(notificationId)
                    .map(r -> Boolean.TRUE.equals(r.getInDlq()) && "2026-12-20".equals(r.getDigestDay()))
                    .orElse(false);
        });

        telegramCircuitBreaker.reset();
        telegramMock.stubFor(WireMock.post("/bot" + SECRET_BOT_TOKEN + "/sendMessage")
                .willReturn(WireMock.okJson("{\"ok\":true,\"result\":{\"message_id\":999}}")));

        mockMvc.perform(post("/admin/dlq/{id}/replay", notificationId)
                        .header("X-Admin-Token", "test-admin-token"))
                .andExpect(status().isOk());

        TestAwait.until("replayed digest delivered", Duration.ofSeconds(15),
                () -> sentRepo.statusOf(notificationId).map(s -> s == SentNotificationStatus.SENT).orElse(false));
        assertThat(rabbitAdmin.getQueueInfo(DLQ_NAME).getMessageCount()).isZero();
    }
}
