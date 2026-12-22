package io.lolance.notification.security;

import io.lolance.notification.config.NotificationProperties;
import io.lolance.security.SecurityStarterProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;
import java.util.Locale;

/**
 * Fail-fast startup validation for service tokens and Telegram bot configuration.
 * Never logs secret values.
 */
@Component
public class NotificationSecretsValidator implements SmartInitializingSingleton {

    private static final Logger log = LoggerFactory.getLogger(NotificationSecretsValidator.class);

    static final int MIN_SECRET_BYTES = 32;
    static final List<String> KNOWN_WEAK_VALUES = List.of(
            "local-admin-token",
            "local-internal-token",
            "dev-admin-token",
            "dev-internal-token",
            "your_admin_token_here",
            "your_internal_token_here",
            "change-me-change-me-change-me-change-me-32"
    );

    private final NotificationProperties notificationProps;
    private final SecurityStarterProperties securityProps;
    private final boolean validateSecrets;
    private final boolean requireTelegramHttps;

    @Autowired
    public NotificationSecretsValidator(
            NotificationProperties notificationProps,
            SecurityStarterProperties securityProps,
            @Value("${notification.security.validate-secrets:true}") boolean validateSecrets,
            @Value("${notification.telegram.require-https:false}") boolean requireTelegramHttps) {
        this.notificationProps = notificationProps;
        this.securityProps = securityProps;
        this.validateSecrets = validateSecrets;
        this.requireTelegramHttps = requireTelegramHttps;
    }

    @Override
    public void afterSingletonsInstantiated() {
        validate();
    }

    public void validate() {
        validateTelegramSettings();
        if (!validateSecrets) {
            return;
        }

        String adminToken = securityProps != null ? securityProps.adminToken() : null;
        String securityInternalToken = securityProps != null ? securityProps.internalToken() : null;
        String notificationInternalToken = notificationProps != null ? notificationProps.internalToken() : null;
        String effectiveInternalToken = isNonBlank(notificationInternalToken)
                ? notificationInternalToken
                : securityInternalToken;

        validateStrongSecret("lolance.security.admin-token", adminToken);
        validateStrongSecret("lolance.security.internal-token", effectiveInternalToken);

        if (constantTimeEquals(adminToken, effectiveInternalToken)) {
            throw new IllegalStateException(
                    "lolance.security.admin-token and lolance.security.internal-token must be distinct secrets");
        }
    }

    private void validateTelegramSettings() {
        if (notificationProps == null || notificationProps.telegram() == null) {
            return;
        }
        var telegram = notificationProps.telegram();
        boolean pollingEnabled = telegram.polling() != null && telegram.polling().enabled();
        boolean telegramSenderEnabled = "telegram".equalsIgnoreCase(notificationProps.sender());

        if ((telegramSenderEnabled || pollingEnabled) && !isNonBlank(telegram.botToken())) {
            throw new IllegalStateException(
                    "notification.telegram.bot-token must be configured when sender=telegram or polling is enabled");
        }

        String baseUrl = telegram.baseUrl();
        if (isNonBlank(baseUrl) && !baseUrl.trim().toLowerCase(Locale.ROOT).startsWith("https://")) {
            if (requireTelegramHttps) {
                throw new IllegalStateException("notification.telegram.base-url must use https://");
            }
            if (telegramSenderEnabled || pollingEnabled) {
                log.warn("notification.telegram.base-url is not using HTTPS; bot token will be sent over cleartext HTTP");
            }
        }
    }

    private static void validateStrongSecret(String name, String value) {
        if (!isNonBlank(value)) {
            throw new IllegalStateException(name + " must be set (no default is provided)");
        }
        if (value.getBytes(StandardCharsets.UTF_8).length < MIN_SECRET_BYTES) {
            throw new IllegalStateException(name + " must be at least " + MIN_SECRET_BYTES + " bytes (UTF-8)");
        }
        for (String knownWeak : KNOWN_WEAK_VALUES) {
            if (constantTimeEquals(value, knownWeak)) {
                throw new IllegalStateException(name + " must not be a known weak development placeholder");
            }
        }
    }

    private static boolean isNonBlank(String value) {
        return value != null && !value.isBlank();
    }

    private static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null) {
            return a == b;
        }
        return MessageDigest.isEqual(sha256(a), sha256(b));
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }
}
