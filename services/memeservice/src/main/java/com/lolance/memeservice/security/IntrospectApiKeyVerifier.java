package com.lolance.memeservice.security;

import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClient;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
public class IntrospectApiKeyVerifier implements ApiKeyVerifier {

    private static final Duration NEGATIVE_CACHE_TTL = Duration.ofSeconds(5);
    private static final int MAX_CACHE_SIZE = 10_000;

    private final RestClient restClient;
    private final Duration positiveCacheTtl;
    private final Map<String, CacheEntry> cache = new ConcurrentHashMap<>();

    public IntrospectApiKeyVerifier(RestClient restClient, Duration positiveCacheTtl) {
        this.restClient = restClient;
        this.positiveCacheTtl = positiveCacheTtl != null ? positiveCacheTtl : Duration.ofSeconds(60);
    }

    @Override
    public Optional<PlayerPrincipal> verify(String apiKey) {
        if (apiKey == null || apiKey.isBlank()) {
            return Optional.empty();
        }

        String cacheKey = sha256Base64(apiKey);
        Instant now = Instant.now();
        CacheEntry cached = cache.get(cacheKey);
        if (cached != null && cached.expiresAt().isAfter(now)) {
            return cached.principal();
        }

        Optional<PlayerPrincipal> resolved = fetchFromExchange(apiKey);
        Duration ttl = resolved.isPresent() ? positiveCacheTtl : NEGATIVE_CACHE_TTL;
        if (!ttl.isZero() && !ttl.isNegative()) {
            evictIfNeeded(now);
            cache.put(cacheKey, new CacheEntry(resolved, now.plus(ttl)));
        }
        return resolved;
    }

    private Optional<PlayerPrincipal> fetchFromExchange(String apiKey) {
        String keyPrefix = apiKey.substring(0, Math.min(8, apiKey.length()));
        try {
            ResponseEntity<PlayerPrincipal> response = restClient.get()
                .uri("/api/me")
                .header("X-API-Key", apiKey)
                .retrieve()
                .toEntity(PlayerPrincipal.class);

            if (response.getStatusCode().is2xxSuccessful()) {
                return Optional.ofNullable(response.getBody());
            }
        } catch (Exception ex) {
            log.debug("API key introspection failed for keyPrefix={}: {}", keyPrefix, ex.getMessage());
        }
        return Optional.empty();
    }

    private void evictIfNeeded(Instant now) {
        if (cache.size() < MAX_CACHE_SIZE) {
            return;
        }
        cache.entrySet().removeIf(entry -> !entry.getValue().expiresAt().isAfter(now));
        if (cache.size() >= MAX_CACHE_SIZE) {
            cache.clear();
        }
    }

    private static String sha256Base64(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm not available", ex);
        }
    }

    private record CacheEntry(Optional<PlayerPrincipal> principal, Instant expiresAt) {
    }
}
