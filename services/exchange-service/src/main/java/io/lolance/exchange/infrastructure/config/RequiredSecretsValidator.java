package io.lolance.exchange.infrastructure.config;

import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Map;

/**
 * Fail-fast startup validation for the three shared secrets. Never logs secret values.
 */
@Component
public class RequiredSecretsValidator implements SmartInitializingSingleton {

    static final int MIN_SECRET_BYTES = 32;

    static final List<String> KNOWN_DEV_VALUES = List.of(
            "dev-internal-token",
            "dev-admin-token",
            "change-me-change-me-change-me-change-me-32"
    );

    private final Map<String, String> secrets;

    @Autowired
    public RequiredSecretsValidator(
            @Value("${exchange.security.internal-token:}") String internalToken,
            @Value("${exchange.security.admin-token:}") String adminToken,
            @Value("${exchange.security.jwt.secret:}") String jwtSecret) {
        this.secrets = Map.of(
                "exchange.security.internal-token", internalToken == null ? "" : internalToken,
                "exchange.security.admin-token", adminToken == null ? "" : adminToken,
                "exchange.security.jwt.secret", jwtSecret == null ? "" : jwtSecret
        );
    }

    // Visible for unit tests constructing the validator with explicit values.
    RequiredSecretsValidator(Map<String, String> secrets) {
        this.secrets = secrets;
    }

    @Override
    public void afterSingletonsInstantiated() {
        validate();
    }

    public void validate() {
        for (Map.Entry<String, String> entry : secrets.entrySet()) {
            String name = entry.getKey();
            String value = entry.getValue();
            if (value == null || value.isBlank()) {
                throw new IllegalStateException(name + " must be set (no default is provided)");
            }
            if (value.getBytes(StandardCharsets.UTF_8).length < MIN_SECRET_BYTES) {
                throw new IllegalStateException(name + " must be at least " + MIN_SECRET_BYTES + " bytes (UTF-8)");
            }
            for (String known : KNOWN_DEV_VALUES) {
                if (constantTimeEquals(value, known)) {
                    throw new IllegalStateException(name + " must not be a known development value");
                }
            }
        }
        List<Map.Entry<String, String>> entries = List.copyOf(secrets.entrySet());
        for (int i = 0; i < entries.size(); i++) {
            for (int j = i + 1; j < entries.size(); j++) {
                if (constantTimeEquals(entries.get(i).getValue(), entries.get(j).getValue())) {
                    throw new IllegalStateException(
                            entries.get(i).getKey() + " and " + entries.get(j).getKey() + " must be distinct secrets");
                }
            }
        }
    }

    private static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null) {
            return a == b;
        }
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }
}
