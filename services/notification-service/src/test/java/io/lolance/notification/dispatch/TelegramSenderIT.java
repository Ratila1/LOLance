package io.lolance.notification.dispatch;

import io.lolance.notification.config.NotificationProperties;
import io.lolance.notification.dispatch.NotificationSender.SendOutcome;
import io.lolance.notification.domain.SendNotification;
import io.lolance.notification.support.WireMockTelegramBase;
import com.github.tomakehurst.wiremock.client.WireMock;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.time.Instant;
import java.util.UUID;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
class TelegramSenderIT extends WireMockTelegramBase {

    @DynamicPropertySource
    static void telegramProperties(DynamicPropertyRegistry registry) {
        registry.add("notification.sender", () -> "telegram");
        registry.add("notification.telegram.base-url", WireMockTelegramBase::telegramBaseUrl);
        registry.add("notification.telegram.bot-token", () -> "test-token");
    }

    @Autowired
    TelegramSender telegramSender;

    @Autowired
    NotificationProperties props;

    @Test
    void successStoresMessageIdAcrossOutcome() {
        stubFor(post(urlEqualTo("/bot" + props.telegram().botToken() + "/sendMessage"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"ok\":true,\"result\":{\"message_id\":42}}")));

        var notification = new SendNotification(
                "test-1", UUID.randomUUID(), UUID.randomUUID(), 123456789L,
                io.lolance.notification.domain.NotificationKind.PRICE_ALERT,
                "Test message", Instant.now(), 0
        );

        var outcome = telegramSender.send(notification);

        assertThat(outcome).isInstanceOf(SendOutcome.Delivered.class);
        assertThat(((SendOutcome.Delivered) outcome).messageId()).isEqualTo(42L);
    }

    @Test
    void rateLimitReadsRetryAfter() {
        stubFor(post(urlEqualTo("/bot" + props.telegram().botToken() + "/sendMessage"))
                .willReturn(aResponse()
                        .withStatus(429)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"ok\":false,\"error_code\":429,\"description\":\"Too Many Requests\",\"parameters\":{\"retry_after\":3}}")));

        var notification = new SendNotification(
                "test-2", UUID.randomUUID(), UUID.randomUUID(), 123456789L,
                io.lolance.notification.domain.NotificationKind.PRICE_ALERT,
                "Test message", Instant.now(), 0
        );

        var outcome = telegramSender.send(notification);

        assertThat(outcome).isInstanceOf(SendOutcome.RateLimited.class);
        assertThat(((SendOutcome.RateLimited) outcome).retryAfterSeconds()).isEqualTo(3);
    }

    @Test
    void forbiddenUnlinksChatAndDeactivatesSubscriptions() {
        stubFor(post(urlEqualTo("/bot" + props.telegram().botToken() + "/sendMessage"))
                .willReturn(aResponse()
                        .withStatus(403)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"ok\":false,\"error_code\":403,\"description\":\"Forbidden: bot was blocked by the user\"}")));

        var notification = new SendNotification(
                "test-3", UUID.randomUUID(), UUID.randomUUID(), 123456789L,
                io.lolance.notification.domain.NotificationKind.PRICE_ALERT,
                "Test message", Instant.now(), 0
        );

        var outcome = telegramSender.send(notification);

        assertThat(outcome).isInstanceOf(SendOutcome.PermanentlyFailed.class);
        assertThat(((SendOutcome.PermanentlyFailed) outcome).reason())
                .isEqualTo(SendOutcome.ChatGoneReason.FORBIDDEN);
    }
}