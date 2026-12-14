package io.lolance.exchange.infrastructure.ratelimit;

import io.lolance.exchange.infrastructure.security.PlayerPrincipal;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.servlet.HandlerInterceptor;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * ADR-0002: Redis fixed-window primary, fail-open local fallback when Redis is down.
 */
class RateLimitInterceptorTest {

    private SimpleMeterRegistry registry;
    private StringRedisTemplate redis;
    private ValueOperations<String, String> ops;

    @BeforeEach
    void setUp() {
        registry = new SimpleMeterRegistry();
        redis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        ops = valueOps;
        when(redis.opsForValue()).thenReturn(ops);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @SuppressWarnings("unchecked")
    private HandlerInterceptor interceptor(StringRedisTemplate redisTemplate, int defaultRps) {
        ObjectProvider<StringRedisTemplate> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(redisTemplate);
        RateLimitConfig config = new RateLimitConfig(provider, registry);
        ReflectionTestUtils.setField(config, "defaultRps", defaultRps);
        ReflectionTestUtils.setField(config, "marketMakerRps", 50);
        return config.rateLimitInterceptor();
    }

    private void authenticatePlayer() {
        PlayerPrincipal principal = new PlayerPrincipal(UUID.randomUUID(), "a@b.c", "PLAYER", "p");
        var auth = new UsernamePasswordAuthenticationToken(principal, null, List.of());
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    @Test
    void redisWithinLimit_allowsAndSetsHeaders() throws Exception {
        when(ops.increment(anyString())).thenReturn(1L);
        authenticatePlayer();

        var response = new MockHttpServletResponse();
        boolean allowed = interceptor(redis, 2).preHandle(new MockHttpServletRequest(), response, new Object());

        assertThat(allowed).isTrue();
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getHeader("X-RateLimit-Limit")).isEqualTo("2");
        assertThat(response.getHeader("X-RateLimit-Remaining")).isEqualTo("1");
        assertThat(registry.get("exchange_rate_limited_total").tag("source", "redis").counter().count()).isZero();
        assertThat(registry.get("exchange_rate_limit_redis_unavailable_total").counter().count()).isZero();
    }

    @Test
    void redisOverLimit_rejects429AndIncrementsRedisCounter() throws Exception {
        when(ops.increment(anyString())).thenReturn(3L);
        authenticatePlayer();

        var response = new MockHttpServletResponse();
        boolean allowed = interceptor(redis, 2).preHandle(new MockHttpServletRequest(), response, new Object());

        assertThat(allowed).isFalse();
        assertThat(response.getStatus()).isEqualTo(429);
        assertThat(response.getHeader("Retry-After")).isEqualTo("1");
        assertThat(response.getContentAsString()).contains("\"code\":\"RATE_LIMITED\"");
        assertThat(registry.get("exchange_rate_limited_total").tag("source", "redis").counter().count()).isEqualTo(1);
        assertThat(registry.get("exchange_rate_limited_total").tag("source", "local_fallback").counter().count()).isZero();
    }

    @Test
    void redisDown_fallsBackToLocalBucketAndCountsUnavailableAndFallbackRejections() throws Exception {
        when(ops.increment(anyString())).thenThrow(new RuntimeException("redis down"));
        authenticatePlayer();
        HandlerInterceptor interceptor = interceptor(redis, 2);

        // Limit is 2 rps locally: first two pass (fail-open), third is rejected by the local bucket.
        assertThat(interceptor.preHandle(new MockHttpServletRequest(), new MockHttpServletResponse(), new Object())).isTrue();
        assertThat(interceptor.preHandle(new MockHttpServletRequest(), new MockHttpServletResponse(), new Object())).isTrue();
        var rejected = new MockHttpServletResponse();
        assertThat(interceptor.preHandle(new MockHttpServletRequest(), rejected, new Object())).isFalse();

        assertThat(rejected.getStatus()).isEqualTo(429);
        assertThat(registry.get("exchange_rate_limit_redis_unavailable_total").counter().count()).isEqualTo(3);
        assertThat(registry.get("exchange_rate_limited_total").tag("source", "local_fallback").counter().count()).isEqualTo(1);
        assertThat(registry.get("exchange_rate_limited_total").tag("source", "redis").counter().count()).isZero();
    }

    @Test
    void noRedisBean_usesLocalFallback() throws Exception {
        authenticatePlayer();

        var response = new MockHttpServletResponse();
        boolean allowed = interceptor(null, 2).preHandle(new MockHttpServletRequest(), response, new Object());

        assertThat(allowed).isTrue();
        assertThat(registry.get("exchange_rate_limit_redis_unavailable_total").counter().count()).isEqualTo(1);
    }
}
