package io.lolance.exchange.infrastructure.ratelimit;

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
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Per-user rate limiter for /api/** and /admin/**.
 * Primary: Redis fixed-window counter per authenticated subject, incremented by one
 * atomic Lua script (INCR + EXPIRE on first hit, so the TTL cannot be lost in a race);
 * works across replicas.
 * Fallback: in-memory token bucket when Redis is unavailable (fail-open to per-replica
 * buckets, ADR-0002). Bucket keys are only ever an authenticated principal or an IP
 * (remote addr, or first X-Forwarded-For entry only when behind a trusted proxy and
 * {@code exchange.rate-limit.trust-forwarded-for=true}) — never a raw header value an
 * unauthenticated caller controls, so rotating fake credentials cannot reset a bucket.
 */
@Configuration
public class RateLimitConfig implements WebMvcConfigurer {
    private static final Logger log = LoggerFactory.getLogger(RateLimitConfig.class);
    private static final long FALLBACK_WARN_THROTTLE_MS = 30_000;

    @Value("${exchange.rate-limit.default-rps:10}")
    private int defaultRps;

    @Value("${exchange.rate-limit.market-maker-rps:50}")
    private int marketMakerRps;

    @Value("${exchange.rate-limit.trust-forwarded-for:false}")
    private boolean trustForwardedFor;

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
                rateLimitedRedisTotal, rateLimitedFallbackTotal, redisUnavailableTotal, trustForwardedFor);
    }

    @Override
    public void addInterceptors(org.springframework.web.servlet.config.annotation.InterceptorRegistry registry) {
        // /api/internal/** is already covered by /api/** (kept explicit in docs/ADR-0002);
        // /admin/** is added so the admin token surface is rate-limited too. MVC
        // interceptors do not apply to WebSocket handlers or actuator endpoints.
        registry.addInterceptor(rateLimitInterceptor()).addPathPatterns("/api/**", "/admin/**");
    }

    static class RateLimitInterceptor implements HandlerInterceptor {
        // Atomic fixed window: INCR and (on the first hit of the window) EXPIRE in one
        // script, so a lost/failed EXPIRE can never leak a key without TTL (Phase 6).
        private static final RedisScript<Long> INCR_WITH_TTL = new DefaultRedisScript<>(
                "local c = redis.call('INCR', KEYS[1]); if c == 1 then redis.call('EXPIRE', KEYS[1], ARGV[2]) end; return c",
                Long.class);
        // Fallback eviction arithmetic: buckets remember last access; a sweep piggybacked
        // on decideLocally runs at most once a minute (CAS-guarded) and drops buckets idle
        // for >10 minutes — 10x the sweep interval, so a live bucket is never swept between
        // uses in any realistic traffic pattern, while dead keys (one-off IPs) still go away.
        private static final long SWEEP_INTERVAL_MS = 60_000;
        private static final Duration IDLE_EVICT_AFTER = Duration.ofMinutes(10);

        private final int defaultRps;
        private final int marketMakerRps;
        private final StringRedisTemplate redis;
        private final Counter rateLimitedRedisTotal;
        private final Counter rateLimitedFallbackTotal;
        private final Counter redisUnavailableTotal;
        private final boolean trustForwardedFor;
        private final AtomicLong lastFallbackWarnMs = new AtomicLong(0);
        private final AtomicLong lastSweepMs = new AtomicLong(0);
        private final Map<String, Bucket> fallbackBuckets = new ConcurrentHashMap<>();

        RateLimitInterceptor(int defaultRps, int marketMakerRps, StringRedisTemplate redis,
                             Counter rateLimitedRedisTotal, Counter rateLimitedFallbackTotal,
                             Counter redisUnavailableTotal) {
            this(defaultRps, marketMakerRps, redis, rateLimitedRedisTotal, rateLimitedFallbackTotal,
                    redisUnavailableTotal, false);
        }

        RateLimitInterceptor(int defaultRps, int marketMakerRps, StringRedisTemplate redis,
                             Counter rateLimitedRedisTotal, Counter rateLimitedFallbackTotal,
                             Counter redisUnavailableTotal, boolean trustForwardedFor) {
            this.defaultRps = defaultRps;
            this.marketMakerRps = marketMakerRps;
            this.redis = redis;
            this.rateLimitedRedisTotal = rateLimitedRedisTotal;
            this.rateLimitedFallbackTotal = rateLimitedFallbackTotal;
            this.redisUnavailableTotal = redisUnavailableTotal;
            this.trustForwardedFor = trustForwardedFor;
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
            // Try Redis fixed-window first (per-second), one atomic Lua script.
            if (redis != null) {
                try {
                    long second = Instant.now().getEpochSecond();
                    String redisKey = "rl:" + key + ":" + second;
                    Long count = redis.execute(INCR_WITH_TTL, List.of(redisKey), String.valueOf(limit), "2");
                    long used = count == null ? 0L : count;
                    boolean allowed = used <= limit;
                    return new RateDecision(allowed, (int) Math.max(0, limit - used), false);
                } catch (Exception e) {
                    // Any Redis/script error: fail open to the local bucket (ADR-0002).
                    return decideLocally(key, limit, e);
                }
            }
            return decideLocally(key, limit, null);
        }

        private RateDecision decideLocally(String key, int limit, Exception redisError) {
            // Redis unavailable: fail-open to the per-replica in-memory token bucket (ADR-0002).
            redisUnavailableTotal.increment();
            warnThrottled(redisError);
            maybeSweepFallbackBuckets();
            Bucket bucket = fallbackBuckets.computeIfAbsent(key, k -> new Bucket(limit));
            bucket.updateLimit(limit);
            boolean allowed = bucket.tryConsume(1);
            return new RateDecision(allowed, (int) Math.floor(bucket.remaining()), true);
        }

        private void maybeSweepFallbackBuckets() {
            long now = System.currentTimeMillis();
            long last = lastSweepMs.get();
            if (now - last >= SWEEP_INTERVAL_MS && lastSweepMs.compareAndSet(last, now)) {
                evictIdleFallbackBuckets(Instant.ofEpochMilli(now));
            }
        }

        /** Package-private seam for tests: drop fallback buckets idle longer than the TTL. */
        void evictIdleFallbackBuckets(Instant now) {
            fallbackBuckets.values().removeIf(
                    bucket -> Duration.between(bucket.lastAccess(), now).compareTo(IDLE_EVICT_AFTER) > 0);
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
            // Non-player authenticated principals: AdminTokenFilter sets the constant
            // "admin", InternalTokenFilter the constant "internal" — server-side constants,
            // not attacker-controlled, so they are safe bucket keys. The anonymous
            // principal ("anonymousUser") falls through to the IP bucket per source.
            if (auth != null && auth.isAuthenticated() && auth.getName() != null
                    && !"anonymousUser".equals(auth.getName())) {
                return "auth:" + auth.getName();
            }
            // Unauthenticated: IP bucket only. Deliberately NO apikey:/raw-header branch —
            // rotating fake X-API-Key headers must not reset the bucket (Phase 6).
            return "ip:" + getClientIp(request);
        }

        private int resolveLimit(HttpServletRequest request) {
            var auth = SecurityContextHolder.getContext().getAuthentication();
            // MM limit only for an authenticated PlayerPrincipal of kind MARKET_MAKER.
            // Deliberately no header-prefix (mm_) branch: unauthenticated callers must
            // not be able to claim the higher limit by naming their key (Phase 6).
            if (auth != null && auth.isAuthenticated() && auth.getPrincipal() instanceof PlayerPrincipal p) {
                if ("MARKET_MAKER".equalsIgnoreCase(p.kind())) return marketMakerRps;
                return defaultRps;
            }
            return defaultRps;
        }

        private String getClientIp(HttpServletRequest request) {
            // X-Forwarded-For is honoured only when exchange.rate-limit.trust-forwarded-for
            // is true (only behind a trusted proxy that sets/strips it); otherwise the
            // real remote addr is used and any spoofed XFF is ignored.
            if (trustForwardedFor) {
                String xfHeader = request.getHeader("X-Forwarded-For");
                if (xfHeader != null && !xfHeader.isBlank()) {
                    return xfHeader.split(",")[0].trim();
                }
            }
            return request.getRemoteAddr();
        }
    }

    private record RateDecision(boolean allowed, int remaining, boolean fallback) {}

    static class Bucket {
        private volatile int limit;
        private double tokens;
        private Instant lastRefill = Instant.now();
        private volatile Instant lastAccess = Instant.now();

        Bucket(int limit) {
            this.limit = Math.max(1, limit);
            this.tokens = this.limit;
        }

        Instant lastAccess() {
            return lastAccess;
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
            lastAccess = now;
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