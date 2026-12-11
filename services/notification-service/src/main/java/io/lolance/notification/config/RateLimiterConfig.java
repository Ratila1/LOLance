package io.lolance.notification.config;

import com.github.benmanes.caffeine.cache.Caffeine;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.Bucket4j;
import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Refill;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.TimeUnit;

@Configuration
public class RateLimiterConfig {

    @Bean
    public ChatRateLimiter chatRateLimiter(NotificationProperties props) {
        return new ChatRateLimiterImpl(props.rateLimit());
    }

    public static class ChatRateLimiterImpl implements ChatRateLimiter {

        private final NotificationProperties.RateLimit config;
        private final ConcurrentMap<Long, Bucket> chatBuckets;
        private final Bucket globalBucket;
        private final io.micrometer.core.instrument.MeterRegistry meterRegistry;

        public ChatRateLimiterImpl(NotificationProperties.RateLimit config) {
            this.config = config;
            this.chatBuckets = new java.util.concurrent.ConcurrentHashMap<>();
            this.globalBucket = Bucket4j.builder()
                    .addLimit(Bandwidth.classic(config.globalPerSecond(), Refill.greedy(config.globalPerSecond(), Duration.ofSeconds(1))))
                    .build();
            this.meterRegistry = null; // Will be injected via setter if needed
        }

        public void setMeterRegistry(io.micrometer.core.instrument.MeterRegistry meterRegistry) {
            this.meterRegistry = meterRegistry;
        }

        @Override
        public void acquire(long chatId) {
            if (!config.enabled()) {
                return;
            }

            // Global bucket
            globalBucket.asBlocking().consume(1);

            // Per-chat bucket
            Bucket chatBucket = chatBuckets.computeIfAbsent(chatId, id -> {
                var bucket = Bucket4j.builder()
                        .addLimit(Bandwidth.classic(config.perChatPerSecond(), Refill.greedy(config.perChatPerSecond(), Duration.ofSeconds(1))))
                        .build();
                return bucket;
            });

            long waitMs = chatBucket.asBlocking().consume(1);
            if (waitMs > 0 && meterRegistry != null) {
                meterRegistry.counter("notification_rate_limited_total").increment();
            }
        }
    }
}