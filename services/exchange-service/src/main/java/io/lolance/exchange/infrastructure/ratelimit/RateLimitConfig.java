package io.lolance.exchange.infrastructure.ratelimit;

import io.lolance.exchange.infrastructure.security.ApiKeyAuthenticationFilter;
import io.lolance.exchange.infrastructure.security.PlayerPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Simple in-memory token bucket rate limiter by {@code playerId} (after authentication).
 * Market-maker keys use a higher limit. No external dependency; works when Redis is down.
 */
@Configuration
public class RateLimitConfig implements WebMvcConfigurer {

    @Value("${exchange.rate-limit.default-rps:10}")
    private int defaultRps;

    @Value("${exchange.rate-limit.market-maker-rps:50}")
    private int marketMakerRps;

    @Bean
    public HandlerInterceptor rateLimitInterceptor() {
        return new RateLimitInterceptor(defaultRps, marketMakerRps);
    }

    @Override
    public void addInterceptors(org.springframework.web.servlet.config.annotation.InterceptorRegistry registry) {
        registry.addInterceptor(rateLimitInterceptor());
    }

    private static class RateLimitInterceptor implements HandlerInterceptor {
        private final int defaultRps;
        private final int marketMakerRps;
        private final Map<String, Bucket> buckets = new ConcurrentHashMap<>();

        RateLimitInterceptor(int defaultRps, int marketMakerRps) {
            this.defaultRps = defaultRps;
            this.marketMakerRps = marketMakerRps;
        }

        @Override
        public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
            String key = resolveKey(request);
            int limit = resolveLimit(request);

            Bucket bucket = buckets.computeIfAbsent(key, k -> new Bucket(limit));
            boolean allowed = bucket.tryConsume(1);

            response.setHeader("X-RateLimit-Limit", String.valueOf(limit));
            if (allowed) {
                response.setHeader("X-RateLimit-Remaining", String.valueOf(Math.max(0, bucket.remaining())));
                return true;
            } else {
                response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
                response.setHeader("X-RateLimit-Remaining", "0");
                response.setHeader("Retry-After", "1");
                return false;
            }
        }

        private String resolveKey(HttpServletRequest request) {
            var auth = SecurityContextHolder.getContext().getAuthentication();
            if (auth != null && auth.isAuthenticated()) {
                Object principal = auth.getPrincipal();
                if (principal instanceof PlayerPrincipal p) {
                    return "player:" + p.playerId();
                }
                return "auth:" + auth.getName();
            }
            String apiKey = request.getHeader(ApiKeyAuthenticationFilter.HEADER);
            if (apiKey != null && !apiKey.isBlank()) {
                return "apikey:" + apiKey;
            }
            String ip = getClientIp(request);
            return "ip:" + ip;
        }

        private int resolveLimit(HttpServletRequest request) {
            var auth = SecurityContextHolder.getContext().getAuthentication();
            if (auth != null && auth.isAuthenticated()) {
                Object principal = auth.getPrincipal();
                if (principal instanceof PlayerPrincipal p) {
                    if ("MARKET_MAKER".equalsIgnoreCase(p.kind())) {
                        return marketMakerRps;
                    }
                }
            }
            String apiKey = request.getHeader(ApiKeyAuthenticationFilter.HEADER);
            if (apiKey != null && apiKey.startsWith("mm_")) {
                return marketMakerRps;
            }
            return defaultRps;
        }

        private String getClientIp(HttpServletRequest request) {
            String xfHeader = request.getHeader("X-Forwarded-For");
            if (xfHeader != null && !xfHeader.isBlank()) {
                return xfHeader.split(",")[0].trim();
            }
            return request.getRemoteAddr();
        }

        private static class Bucket {
            private final int limit;
            private double tokens;
            private Instant lastRefill = Instant.now();

            Bucket(int limit) {
                this.limit = limit;
                this.tokens = limit;
            }

            private synchronized void refill() {
                Instant now = Instant.now();
                double elapsed = java.time.Duration.between(lastRefill, now).toMillis() / 1000.0;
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

            double remaining() {
                refill();
                return tokens;
            }
        }
    }
}
