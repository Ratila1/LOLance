package io.lolance.exchange.infrastructure.ratelimit;

import io.lolance.exchange.infrastructure.security.ApiKeyAuthenticationFilter;
import io.lolance.exchange.infrastructure.security.PlayerPrincipal;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Per-user rate limiter for /api/**.
 * Primary: Redis fixed-window counter per user/key (works across replicas).
 * Fallback: in-memory token bucket when Redis is unavailable (fail-open, see ADR-0002).
 */
@Configuration
public class RateLimitConfig implements WebMvcConfigurer {
    private static final Logger log = LoggerFactory.getLogger(RateLimitConfig.class);
    private static final long FALLBACK_WARN_THROTTLE_MS = 30_000;

    @Value("${exchange.rate-limit.default-rps:10}")
    private int defaultRps;

    @Value("${exchange.rate-limit.market-maker-rps:50}")
    private int marketMakerRps;

    private final StringRedisTemplate redis;
    private final Counter rateLimitedRedisTotal;
    private final Counter rateLimitedFallbackTotal;
    private final Counter redisUnavailableTotal;

    public RateLimitConfig(ObjectProvider<StringRedisTemplate> redisProvider, MeterRegistry meterRegistry) {
        // May be null when Redis autoconfiguration is absent: limiter then runs purely on the local fallback.
        this.redis = redisProvider.getIfAvailable();
        this.rateLimitedRedisTotal = Counter.builder("exchange_rate_limited_total")
                .description("Total API requests rejected by exchange rate limiter")
                .tag("source", "redis")
                .register(meterRegistry);
        this.rateLimitedFallbackTotal = Counter.builder("exchange_rate_limited_total")
                .description("Total API requests rejected by exchange rate limiter")
                .tag("source", "local_fallback")
                .register(meterRegistry);
        this.redisUnavailableTotal = Counter.builder("exchange_rate_limit_redis_unavailable_total")
                .description("Total rate-limit decisions served by the in-memory fallback because Redis was unavailable")
                .register(meterRegistry);
    }

    @Bean
    public HandlerInterceptor rateLimitInterceptor() {
        return new RateLimitInterceptor(defaultRps, marketMakerRps, redis,
                rateLimitedRedisTotal, rateLimitedFallbackTotal, redisUnavailableTotal);
    }

    @Override
    public void addInterceptors(org.springframework.web.servlet.config.annotation.InterceptorRegistry registry) {
        registry.addInterceptor(rateLimitInterceptor()).addPathPatterns("/api/**");
    }

    static class RateLimitInterceptor implements HandlerInterceptor {
        private final int defaultRps;
        private final int marketMakerRps;
        private final StringRedisTemplate redis;
        private final Counter rateLimitedRedisTotal;
        private final Counter rateLimitedFallbackTotal;
        private final Counter redisUnavailableTotal;
        private final AtomicLong lastFallbackWarnMs = new AtomicLong(0);
        private final Map<String, Bucket> fallbackBuckets = new ConcurrentHashMap<>();

        RateLimitInterceptor(int defaultRps, int marketMakerRps, StringRedisTemplate redis,
                             Counter rateLimitedRedisTotal, Counter rateLimitedFallbackTotal,
                             Counter redisUnavailableTotal) {
            this.defaultRps = defaultRps;
            this.marketMakerRps = marketMakerRps;
            this.redis = redis;
            this.rateLimitedRedisTotal = rateLimitedRedisTotal;
            this.rateLimitedFallbackTotal = rateLimitedFallbackTotal;
            this.redisUnavailableTotal = redisUnavailableTotal;
        }

        @Override
        public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
            String key = resolveKey(request);
            int limit = resolveLimit(request);
            RateDecision decision = decide(key, limit);

            response.setHeader("X-RateLimit-Limit", String.valueOf(limit));
            response.setHeader("X-RateLimit-Remaining", String.valueOf(Math.max(0, decision.remaining())));
            if (decision.allowed()) {
                return true;
            }
            (decision.fallback() ? rateLimitedFallbackTotal : rateLimitedRedisTotal).increment();
            response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
            response.setHeader("Retry-After", "1");
            response.setContentType("application/problem+json");
            response.getWriter().write("{\"type\":\"about:blank\",\"title\":\"Too Many Requests\",\"status\":429,\"detail\":\"Rate limit exceeded\",\"code\":\"RATE_LIMITED\",\"traceId\":\"\"}");
            return false;
        }

        private RateDecision decide(String key, int limit) {
            // Try Redis fixed-window first (per-second).
            if (redis != null) {
                try {
                    long second = Instant.now().getEpochSecond();
                    String redisKey = "rl:" + key + ":" + second;
                    Long count = redis.opsForValue().increment(redisKey);
                    if (count != null && count == 1L) {
                        try {
                            redis.expire(redisKey, Duration.ofSeconds(2));
                        } catch (Exception expireError) {
                            // The counter was already incremented; a lost TTL only leaks one key until Redis evicts it.
                            log.debug("Failed to set TTL on rate-limit key {}: {}", redisKey, expireError.toString());
                        }
                    }
                    long used = count == null ? 0L : count;
                    boolean allowed = used <= limit;
                    return new RateDecision(allowed, (int) Math.max(0, limit - used), false);
                } catch (Exception e) {
                    return decideLocally(key, limit, e);
                }
            }
            return decideLocally(key, limit, null);
        }

        private RateDecision decideLocally(String key, int limit, Exception redisError) {
            // Redis unavailable: fail-open to the per-replica in-memory token bucket (ADR-0002).
            redisUnavailableTotal.increment();
            warnThrottled(redisError);
            Bucket bucket = fallbackBuckets.computeIfAbsent(key, k -> new Bucket(limit));
            bucket.updateLimit(limit);
            boolean allowed = bucket.tryConsume(1);
            return new RateDecision(allowed, (int) Math.floor(bucket.remaining()), true);
        }

        private void warnThrottled(Exception redisError) {
            long now = System.currentTimeMillis();
            long last = lastFallbackWarnMs.get();
            if (now - last >= FALLBACK_WARN_THROTTLE_MS && lastFallbackWarnMs.compareAndSet(last, now)) {
                log.warn("Redis rate limiter unavailable, using in-memory fallback: {}",
                        redisError == null ? "no StringRedisTemplate bean" : redisError.toString());
            }
        }

        private String resolveKey(HttpServletRequest request) {
            var auth = SecurityContextHolder.getContext().getAuthentication();
            if (auth != null && auth.isAuthenticated() && auth.getPrincipal() instanceof PlayerPrincipal p) {
                return "player:" + p.playerId();
            }
            if (auth != null && auth.isAuthenticated() && auth.getName() != null) {
                return "auth:" + auth.getName();
            }
            String apiKey = request.getHeader(ApiKeyAuthenticationFilter.HEADER);
            if (apiKey != null && !apiKey.isBlank()) {
                return "apikey:" + Integer.toHexString(apiKey.hashCode());
            }
            return "ip:" + getClientIp(request);
        }

        private int resolveLimit(HttpServletRequest request) {
            var auth = SecurityContextHolder.getContext().getAuthentication();
            if (auth != null && auth.isAuthenticated() && auth.getPrincipal() instanceof PlayerPrincipal p) {
                if ("MARKET_MAKER".equalsIgnoreCase(p.kind())) return marketMakerRps;
                return defaultRps;
            }
            String apiKey = request.getHeader(ApiKeyAuthenticationFilter.HEADER);
            if (apiKey != null && apiKey.startsWith("mm_")) return marketMakerRps;
            return defaultRps;
        }

        private String getClientIp(HttpServletRequest request) {
            String xfHeader = request.getHeader("X-Forwarded-For");
            if (xfHeader != null && !xfHeader.isBlank()) {
                return xfHeader.split(",")[0].trim();
            }
            return request.getRemoteAddr();
        }
    }

    private record RateDecision(boolean allowed, int remaining, boolean fallback) {}

    static class Bucket {
        private volatile int limit;
        private double tokens;
        private Instant lastRefill = Instant.now();

        Bucket(int limit) {
            this.limit = Math.max(1, limit);
            this.tokens = this.limit;
        }

        synchronized void updateLimit(int newLimit) {
            int safe = Math.max(1, newLimit);
            if (safe != this.limit) {
                this.limit = safe;
                this.tokens = Math.min(this.tokens, safe);
            }
        }

        private synchronized void refill() {
            Instant now = Instant.now();
            double elapsed = Math.max(0, java.time.Duration.between(lastRefill, now).toNanos() / 1_000_000_000.0);
            lastRefill = now;
            tokens = Math.min(limit, tokens + elapsed * limit);
        }

        synchronized boolean tryConsume(int n) {
            refill();
            if (tokens >= n) {
                tokens -= n;
                return true;
            }
            return false;
        }

        synchronized double remaining() {
            refill();
            return tokens;
        }
    }
}