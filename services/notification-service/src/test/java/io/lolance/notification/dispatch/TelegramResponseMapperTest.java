package io.lolance.notification.dispatch;

import io.lolance.notification.dispatch.NotificationSender.SendOutcome;
import io.lolance.notification.domain.SendNotification;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class TelegramResponseMapperTest {

    @Test
    void successStoresMessageIdAcrossOutcome() {
        String body = "{\"ok\":true,\"result\":{\"message_id\":42}}";
        var outcome = TelegramResponseMapper.parse(200, body);

        assertThat(outcome).isInstanceOf(SendOutcome.Delivered.class);
        assertThat(((SendOutcome.Delivered) outcome).messageId()).isEqualTo(42L);
    }

    @Test
    void rateLimitReadsRetryAfter() {
        String body = "{\"ok\":false,\"error_code\":429,\"description\":\"Too Many Requests\",\"parameters\":{\"retry_after\":3}}";
        var outcome = TelegramResponseMapper.parse(429, body);

        assertThat(outcome).isInstanceOf(SendOutcome.RateLimited.class);
        assertThat(((SendOutcome.RateLimited) outcome).retryAfterSeconds()).isEqualTo(3);
    }

    @Test
    void rateLimitWithoutRetryAfterFallsBackToFive() {
        String body = "{\"ok\":false,\"error_code\":429,\"description\":\"Too Many Requests\"}";
        var outcome = TelegramResponseMapper.parse(429, body);

        assertThat(outcome).isInstanceOf(SendOutcome.RateLimited.class);
        assertThat(((SendOutcome.RateLimited) outcome).retryAfterSeconds()).isEqualTo(5);
    }

    @Test
    void rateLimitWithZeroRetryAfterFallsBackToFive() {
        String body = "{\"ok\":false,\"error_code\":429,\"description\":\"Too Many Requests\",\"parameters\":{\"retry_after\":0}}";
        var outcome = TelegramResponseMapper.parse(429, body);

        assertThat(outcome).isInstanceOf(SendOutcome.RateLimited.class);
        assertThat(((SendOutcome.RateLimited) outcome).retryAfterSeconds()).isEqualTo(5);
    }

    @Test
    void htmlErrorPageIsTemporaryFailure() {
        String body = "<html><body>Internal Server Error</body></html>";
        var outcome = TelegramResponseMapper.parse(500, body);

        assertThat(outcome).isInstanceOf(SendOutcome.TemporaryFailure.class);
    }

    @Test
    void forbiddenUnlinksChatAndDeactivatesSubscriptions() {
        String body = "{\"ok\":false,\"error_code\":403,\"description\":\"Forbidden: bot was blocked by the user\"}";
        var outcome = TelegramResponseMapper.parse(403, body);

        assertThat(outcome).isInstanceOf(SendOutcome.PermanentlyFailed.class);
        assertThat(((SendOutcome.PermanentlyFailed) outcome).reason())
                .isEqualTo(SendOutcome.ChatGoneReason.FORBIDDEN);
    }

    @Test
    void chatNotFoundIsPermanent() {
        String body = "{\"ok\":false,\"error_code\":400,\"description\":\"Bad Request: chat not found\"}";
        var outcome = TelegramResponseMapper.parse(400, body);

        assertThat(outcome).isInstanceOf(SendOutcome.PermanentlyFailed.class);
        assertThat(((SendOutcome.PermanentlyFailed) outcome).reason())
                .isEqualTo(SendOutcome.ChatGoneReason.CHAT_NOT_FOUND);
    }

    @Test
    void badRequestHtmlParseErrorIsNotPermanentUnlink() {
        String body = "{\"ok\":false,\"error_code\":400,\"description\":\"Bad Request: can't parse entities\"}";
        var outcome = TelegramResponseMapper.parse(400, body);

        assertThat(outcome).isInstanceOf(SendOutcome.TemporaryFailure.class);
        assertThat(outcome).isNotInstanceOf(SendOutcome.PermanentlyFailed.class);
    }

    @Test
    void userDeactivatedIsPermanent() {
        String body = "{\"ok\":false,\"error_code\":400,\"description\":\"Bad Request: user is deactivated\"}";
        var outcome = TelegramResponseMapper.parse(400, body);

        assertThat(outcome).isInstanceOf(SendOutcome.PermanentlyFailed.class);
        assertThat(((SendOutcome.PermanentlyFailed) outcome).reason())
                .isEqualTo(SendOutcome.ChatGoneReason.USER_DEACTIVATED);
    }
}