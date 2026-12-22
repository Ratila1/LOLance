package io.lolance.notification.dispatch;

import io.lolance.notification.config.NotificationProperties;
import io.lolance.notification.config.RateLimiterConfig;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

class ChatRateLimiterTest {

    @Test
    void sameChatIsSpacedByOneSecond() {
        var config = new NotificationProperties.RateLimit(true, 1, 100, Duration.ofHours(1));
        var limiter = new RateLimiterConfig.ChatRateLimiterImpl(config);

        var start = System.currentTimeMillis();
        limiter.acquire(123L);
        limiter.acquire(123L);
        limiter.acquire(123L);
        var elapsed = System.currentTimeMillis() - start;

        assertThat(elapsed).isGreaterThanOrEqualTo(2000L); // 3 calls at 1/sec = at least 2 seconds
    }

    @Test
    void differentChatsProceedInParallel() {
        var config = new NotificationProperties.RateLimit(true, 1, 100, Duration.ofHours(1));
        var limiter = new RateLimiterConfig.ChatRateLimiterImpl(config);

        var start = System.currentTimeMillis();
        
        // Two different chats - should not block each other
        limiter.acquire(111L);
        limiter.acquire(222L);
        
        var elapsed = System.currentTimeMillis() - start;
        assertThat(elapsed).isLessThan(1000L); // Should be nearly instant
    }

    @Test
    void globalBucketCapsThroughput() throws InterruptedException {
        var config = new NotificationProperties.RateLimit(true, 100, 5, Duration.ofHours(1)); // 5 global per second
        var limiter = new RateLimiterConfig.ChatRateLimiterImpl(config);

        var start = System.currentTimeMillis();
        for (int i = 0; i < 30; i++) {
            limiter.acquire(1000L + i); // Different chats
        }
        var elapsed = System.currentTimeMillis() - start;

        // 30 messages at 5/sec global = at least 6 seconds
        assertThat(elapsed).isGreaterThanOrEqualTo(5000L);
    }

    @Test
    void disabledFlagSkipsWaiting() {
        var config = new NotificationProperties.RateLimit(false, 1, 5, Duration.ofHours(1));
        var limiter = new RateLimiterConfig.ChatRateLimiterImpl(config);

        var start = System.currentTimeMillis();
        for (int i = 0; i < 100; i++) {
            limiter.acquire(1L);
        }
        var elapsed = System.currentTimeMillis() - start;

        assertThat(elapsed).isLessThan(100L); // Should be nearly instant
    }

    @Test
    void rateLimitedMetricIncrementedOnlyWhenWaiting() {
        var registry = new io.micrometer.core.instrument.simple.SimpleMeterRegistry();
        var metrics = new io.lolance.notification.observability.NotificationMetrics(registry);
        var config = new NotificationProperties.RateLimit(true, 1, 100, Duration.ofHours(1));
        var limiter = new RateLimiterConfig.ChatRateLimiterImpl(config, metrics);

        limiter.acquire(999L);
        assertThat(registry.counter("notification_rate_limited_total").count()).isEqualTo(0.0);

        limiter.acquire(999L);
        assertThat(registry.counter("notification_rate_limited_total").count()).isEqualTo(1.0);
    }

    @Test
    void singleChatBurstDoesNotConsumeGlobalTokensForOtherChats() throws Exception {
        var config = new NotificationProperties.RateLimit(true, 1, 2, Duration.ofHours(1));
        var limiter = new RateLimiterConfig.ChatRateLimiterImpl(config);

        // Prime chat 1 so its next call will block on chatBucket (1/s)
        limiter.acquire(1L);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            var chat1Future = pool.submit(() -> limiter.acquire(1L));
            Thread.sleep(50);
            // Chat 2 should still acquire its permit immediately because chat 1 waited on chatBucket before touching globalBucket
            long start = System.currentTimeMillis();
            limiter.acquire(2L);
            long elapsed = System.currentTimeMillis() - start;
            assertThat(elapsed).isLessThan(400L);
            chat1Future.get(5, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
    }
}