package io.lolance.exchange.application.auth;

import io.lolance.exchange.domain.model.ApiKey;
import io.lolance.exchange.infrastructure.persistence.ApiKeyRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

import static io.lolance.exchange.infrastructure.security.ApiKeyAuthenticationFilter.sha256Hex;

@Service
public class ApiKeyService {
    private static final SecureRandom RANDOM = new SecureRandom();
    static final Duration KEY_TTL = Duration.ofDays(90);

    private final ApiKeyRepository apiKeyRepository;
    private final String env;

    public ApiKeyService(ApiKeyRepository apiKeyRepository,
                         @Value("${exchange.security.api-key-env:local}") String env) {
        this.apiKeyRepository = apiKeyRepository;
        this.env = env;
    }

    @Transactional
    public String issueKey(UUID playerId, String name) {
        String rawKey = generateRawKey();
        String hash = sha256Hex(rawKey);
        String prefix = rawKey.substring(0, Math.min(12, rawKey.length()));
        Instant now = Instant.now();
        apiKeyRepository.insert(new ApiKey(hash, prefix, playerId, name, now, null, now.plus(KEY_TTL), false));
        return rawKey;
    }

    @Transactional
    public String rotateKey(UUID playerId, String name) {
        apiKeyRepository.revokeAllByPlayerId(playerId);
        return issueKey(playerId, name);
    }

    private String generateRawKey() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String random = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        return "lol_" + env + "_" + random;
    }
}
