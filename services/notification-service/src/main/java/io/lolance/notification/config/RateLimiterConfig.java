package io.lolance.notification.config;

import com.github.benmanes.caffeine.cache.Caffeine;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.Bucket4j;
import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Refill;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

@Configuration
public class RateLimiterConfig {

    @Bean
    public ChatRateLimiter chatRateLimiter(NotificationProperties props) {
        return new ChatRateLimiterImpl(props.rateLimit());
    }

    public static class ChatRateLimiterImpl implements ChatRateLimiter {

        private final NotificationProperties.RateLimit config;
        private final ConcurrentMap<Long, Bucket> chatBuckets = new ConcurrentHashMap<>();
        private final Bucket globalBucket;
        private io.micrometer.core.instrument.MeterRegistry meterRegistry;

        public ChatRateLimiterImpl(NotificationProperties.RateLimit config) {
            this.config = config;
            this.globalBucket = Bucket4j.builder()
                    .addLimit(Bandwidth.simple(config.globalPerSecond(), Duration.ofSeconds(1)))
                    .build();
        }

        public void setMeterRegistry(io.micrometer.core.instrument.MeterRegistry meterRegistry) {
            this.meterRegistry = meterRegistry;
        }

        public void acquire(long chatId) {
            if (!config.enabled()) {
                return;
            }

            // Global bucket
            globalBucket.asBlocking().consume(1);

            // Per-chat bucket
            Bucket chatBucket = chatBuckets.computeIfAbsent(chatId, id -> 
                Bucket4j.builder()
                        .addLimit(Bandwidth.simple(config.perChatPerSecond(), Duration.ofSeconds(1)))
                        .build()
            );

            chatBucket.asBlocking().consume(1);
            if (meterRegistry != null) {
                meterRegistry.counter("notification_rate_limited_total").increment();
            }
        }
    }
}