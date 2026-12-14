package io.lolance.exchange.infrastructure.ratelimit;

import io.lolance.exchange.infrastructure.security.PlayerPrincipal;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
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
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * ADR-0002: Redis fixed-window (atomic Lua) primary, fail-open local fallback when
 * Redis is down. Phase 6: bucket keys are never attacker-controlled header values.
 */
class RateLimitInterceptorTest {

    private SimpleMeterRegistry registry;
    private StringRedisTemplate redis;

    @BeforeEach
    void setUp() {
        registry = new SimpleMeterRegistry();
        redis = mock(StringRedisTemplate.class);
    }

    @SuppressWarnings("unchecked")
    private void stubRedisCount(long count) {
        when(redis.execute(any(RedisScript.class), anyList(), anyString(), anyString())).thenReturn(count);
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
        authenticatePlayer("HUMAN");
    }

    private void authenticatePlayer(String kind) {
        PlayerPrincipal principal = new PlayerPrincipal(UUID.randomUUID(), "a@b.c", kind, "p");
        var auth = new UsernamePasswordAuthenticationToken(principal, null, List.of());
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    @Test
    void redisWithinLimit_allowsAndSetsHeaders() throws Exception {
        stubRedisCount(1L);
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
        stubRedisCount(3L);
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
        when(redis.execute(any(RedisScript.class), anyList(), anyString(), anyString()))
                .thenThrow(new RuntimeException("redis down"));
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
    void redisPath_usesAtomicLuaScriptWithTtl() throws Exception {
        stubRedisCount(1L);
        authenticatePlayer();

        assertThat(interceptor(redis, 2).preHandle(new MockHttpServletRequest(), new MockHttpServletResponse(), new Object())).isTrue();

        @SuppressWarnings("unchecked")
        var scriptCaptor = org.mockito.ArgumentCaptor.forClass(RedisScript.class);
        verify(redis).execute(scriptCaptor.capture(), anyList(), anyString(), anyString());
        assertThat(scriptCaptor.getValue().getScriptAsString())
                .contains("INCR").contains("EXPIRE");
    }

    @Test
    void rotatedFakeApiKeyHeaders_doNotResetIpBucket() throws Exception {
        HandlerInterceptor interceptor = interceptor(null, 2);
        assertThat(interceptor.preHandle(requestWith("9.9.9.9", "fake-key-1", null), new MockHttpServletResponse(), new Object())).isTrue();
        assertThat(interceptor.preHandle(requestWith("9.9.9.9", "fake-key-2-different", null), new MockHttpServletResponse(), new Object())).isTrue();
        // Third request from same IP with yet another fake key: same bucket, exhausted.
        assertThat(interceptor.preHandle(requestWith("9.9.9.9", "fake-key-3-rotated", null), new MockHttpServletResponse(), new Object())).isFalse();
    }

    @Test
    void mmPrefixedKeyWithoutAuth_doesNotGetMarketMakerLimit() throws Exception {
        stubRedisCount(1L);
        var response = new MockHttpServletResponse();
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.addHeader("X-API-Key", "mm_fake-unauthenticated");

        assertThat(interceptor(redis, 10).preHandle(req, response, new Object())).isTrue();
        assertThat(response.getHeader("X-RateLimit-Limit")).isEqualTo("10");
    }

    @Test
    void authenticatedMarketMaker_getsMarketMakerLimit() throws Exception {
        stubRedisCount(1L);
        authenticatePlayer("MARKET_MAKER");
        var response = new MockHttpServletResponse();

        assertThat(interceptor(redis, 10).preHandle(new MockHttpServletRequest(), response, new Object())).isTrue();
        assertThat(response.getHeader("X-RateLimit-Limit")).isEqualTo("50");
    }

    @Test
    void spoofedXffIgnoredByDefault_sharesRemoteAddrBucket() throws Exception {
        HandlerInterceptor interceptor = interceptor(null, 2);
        assertThat(interceptor.preHandle(requestWith("7.7.7.7", null, "1.1.1.1"), new MockHttpServletResponse(), new Object())).isTrue();
        assertThat(interceptor.preHandle(requestWith("7.7.7.7", null, "2.2.2.2"), new MockHttpServletResponse(), new Object())).isTrue();
        assertThat(interceptor.preHandle(requestWith("7.7.7.7", null, "3.3.3.3"), new MockHttpServletResponse(), new Object())).isFalse();
    }

    @Test
    void xffHonouredWhenTrustForwardedFor() throws Exception {
        ObjectProvider<StringRedisTemplate> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(null);
        RateLimitConfig config = new RateLimitConfig(provider, registry);
        ReflectionTestUtils.setField(config, "defaultRps", 2);
        ReflectionTestUtils.setField(config, "marketMakerRps", 50);
        ReflectionTestUtils.setField(config, "trustForwardedFor", true);
        HandlerInterceptor interceptor = config.rateLimitInterceptor();

        // Distinct XFF buckets: A, B, A pass (limit 2 each), third A is rejected.
        assertThat(interceptor.preHandle(requestWith("7.7.7.7", null, "1.1.1.1"), new MockHttpServletResponse(), new Object())).isTrue();
        assertThat(interceptor.preHandle(requestWith("7.7.7.7", null, "2.2.2.2"), new MockHttpServletResponse(), new Object())).isTrue();
        assertThat(interceptor.preHandle(requestWith("7.7.7.7", null, "1.1.1.1"), new MockHttpServletResponse(), new Object())).isTrue();
        assertThat(interceptor.preHandle(requestWith("7.7.7.7", null, "1.1.1.1"), new MockHttpServletResponse(), new Object())).isFalse();
    }

    @Test
    void idleFallbackBucket_evictedBySweep() throws Exception {
        authenticatePlayer();
        HandlerInterceptor interceptor = interceptor(null, 2);
        assertThat(interceptor.preHandle(new MockHttpServletRequest(), new MockHttpServletResponse(), new Object())).isTrue();

        @SuppressWarnings("unchecked")
        var buckets = (java.util.Map<String, ?>) ReflectionTestUtils.getField(interceptor, "fallbackBuckets");
        assertThat(buckets).isNotEmpty();

        var typed = (RateLimitConfig.RateLimitInterceptor) interceptor;
        typed.evictIdleFallbackBuckets(java.time.Instant.now().plus(java.time.Duration.ofMinutes(11)));
        assertThat(buckets).isEmpty();
    }

    private MockHttpServletRequest requestWith(String remoteAddr, String apiKey, String xff) {
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setRemoteAddr(remoteAddr);
        if (apiKey != null) req.addHeader("X-API-Key", apiKey);
        if (xff != null) req.addHeader("X-Forwarded-For", xff);
        return req;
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
