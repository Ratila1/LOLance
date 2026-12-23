package io.lolance.notification.security;

import io.lolance.notification.config.NotificationProperties;
import io.lolance.security.SecurityStarterProperties;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class NotificationSecretsValidatorTest {

    private static final String VALID_ADMIN = "admin-token-with-at-least-32-bytes-length-1234";
    private static final String VALID_INTERNAL = "internal-token-with-at-least-32-bytes-length-5678";

    @Test
    void acceptsStrongDistinctSecretsAndLogSenderWithoutBotToken() {
        var validator = new NotificationSecretsValidator(
                notifProps("log", "https://api.telegram.org", "", false, VALID_INTERNAL),
                secProps(VALID_INTERNAL, VALID_ADMIN),
                true,
                false
        );

        assertThatCode(validator::validate).doesNotThrowAnyException();
    }

    @Test
    void rejectsBlankShortWeakOrDuplicateAdminAndInternalTokens() {
        assertThatThrownBy(() -> new NotificationSecretsValidator(
                notifProps("log", "https://api.telegram.org", "", false, VALID_INTERNAL),
                secProps(VALID_INTERNAL, "   "),
                true,
                false
        ).validate()).isInstanceOf(IllegalStateException.class);

        assertThatThrownBy(() -> new NotificationSecretsValidator(
                notifProps("log", "https://api.telegram.org", "", false, VALID_INTERNAL),
                secProps(VALID_INTERNAL, "too-short"),
                true,
                false
        ).validate()).isInstanceOf(IllegalStateException.class);

        assertThatThrownBy(() -> new NotificationSecretsValidator(
                notifProps("log", "https://api.telegram.org", "", false, VALID_INTERNAL),
                secProps(VALID_INTERNAL, "local-admin-token"),
                true,
                false
        ).validate()).isInstanceOf(IllegalStateException.class);

        assertThatThrownBy(() -> new NotificationSecretsValidator(
                notifProps("log", "https://api.telegram.org", "", false, VALID_ADMIN),
                secProps(VALID_ADMIN, VALID_ADMIN),
                true,
                false
        ).validate()).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void rejectsTelegramSenderOrPollingWithoutBotToken() {
        assertThatThrownBy(() -> new NotificationSecretsValidator(
                notifProps("telegram", "https://api.telegram.org", "", false, VALID_INTERNAL),
                secProps(VALID_INTERNAL, VALID_ADMIN),
                true,
                false
        ).validate()).isInstanceOf(IllegalStateException.class);

        assertThatThrownBy(() -> new NotificationSecretsValidator(
                notifProps("log", "https://api.telegram.org", "  ", true, VALID_INTERNAL),
                secProps(VALID_INTERNAL, VALID_ADMIN),
                true,
                false
        ).validate()).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void enforcesHttpsWhenRequireHttpsIsTrue() {
        assertThatThrownBy(() -> new NotificationSecretsValidator(
                notifProps("telegram", "http://telegram-proxy:8080", "123:ABC", false, VALID_INTERNAL),
                secProps(VALID_INTERNAL, VALID_ADMIN),
                true,
                true
        ).validate()).isInstanceOf(IllegalStateException.class);

        assertThatCode(() -> new NotificationSecretsValidator(
                notifProps("telegram", "http://telegram-proxy:8080", "123:ABC", false, VALID_INTERNAL),
                secProps(VALID_INTERNAL, VALID_ADMIN),
                true,
                false
        ).validate()).doesNotThrowAnyException();
    }

    private static NotificationProperties notifProps(
            String sender,
            String baseUrl,
            String botToken,
            boolean pollingEnabled,
            String internalToken) {
        var telegram = new NotificationProperties.Telegram(
                baseUrl,
                botToken,
                "test_bot",
                new NotificationProperties.Telegram.Polling(pollingEnabled),
                null
        );
        return new NotificationProperties(sender, null, telegram, null, null, null, null,
                "http://localhost:8081", "http://localhost:8083", internalToken, null);
    }

    private static SecurityStarterProperties secProps(String internalToken, String adminToken) {
        return new SecurityStarterProperties(
                new SecurityStarterProperties.ApiKey("introspect", "http://localhost:8081", true, Duration.ofSeconds(60)),
                internalToken,
                adminToken,
                new SecurityStarterProperties.Cors(List.of())
        );
    }
}
