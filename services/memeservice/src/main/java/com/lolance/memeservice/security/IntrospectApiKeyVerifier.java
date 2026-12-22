package com.lolance.memeservice.security;

import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
public class IntrospectApiKeyVerifier implements ApiKeyVerifier {

    private static final Duration NEGATIVE_CACHE_TTL = Duration.ofSeconds(5);
    private static final int MAX_CACHE_SIZE = 10_000;
    private static final int EVICTION_BATCH_SIZE = 1_000;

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

        FetchResult result = fetchFromExchange(apiKey);
        if (result.cacheable()) {
            Duration ttl = result.principal().isPresent() ? positiveCacheTtl : NEGATIVE_CACHE_TTL;
            if (!ttl.isZero() && !ttl.isNegative()) {
                evictIfNeeded(now);
                cache.put(cacheKey, new CacheEntry(result.principal(), now.plus(ttl)));
            }
        }
        return result.principal();
    }

    private FetchResult fetchFromExchange(String apiKey) {
        String keyPrefix = apiKey.substring(0, Math.min(8, apiKey.length()));
        try {
            ResponseEntity<PlayerPrincipal> response = restClient.get()
                .uri("/api/me")
                .header("X-API-Key", apiKey)
                .retrieve()
                .toEntity(PlayerPrincipal.class);

            if (response.getStatusCode().is2xxSuccessful()) {
                return new FetchResult(Optional.ofNullable(response.getBody()), true);
            }
            if (response.getStatusCode() == HttpStatus.UNAUTHORIZED
                || response.getStatusCode() == HttpStatus.FORBIDDEN) {
                return new FetchResult(Optional.empty(), true);
            }
            return new FetchResult(Optional.empty(), false);
        } catch (HttpClientErrorException.Unauthorized | HttpClientErrorException.Forbidden ex) {
            return new FetchResult(Optional.empty(), true);
        } catch (Exception ex) {
            log.debug("API key introspection failed transiently for keyPrefix={}: {}", keyPrefix, ex.getMessage());
            return new FetchResult(Optional.empty(), false);
        }
    }

    private void evictIfNeeded(Instant now) {
        if (cache.size() < MAX_CACHE_SIZE) {
            return;
        }
        cache.entrySet().removeIf(entry -> !entry.getValue().expiresAt().isAfter(now));
        if (cache.size() < MAX_CACHE_SIZE) {
            return;
        }
        int toRemove = Math.max(1, Math.min(EVICTION_BATCH_SIZE, cache.size()));
        List<String> oldestKeys = cache.entrySet().stream()
            .sorted(Comparator.comparing(entry -> entry.getValue().expiresAt()))
            .limit(toRemove)
            .map(Map.Entry::getKey)
            .toList();
        oldestKeys.forEach(cache::remove);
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

    private record FetchResult(Optional<PlayerPrincipal> principal, boolean cacheable) {
    }

    private record CacheEntry(Optional<PlayerPrincipal> principal, Instant expiresAt) {
    }
}
