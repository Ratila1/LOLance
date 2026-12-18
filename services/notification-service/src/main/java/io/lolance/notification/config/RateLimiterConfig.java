package io.lolance.notification.config;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import io.lolance.notification.dispatch.ChatRateLimiter;
import io.lolance.notification.observability.NotificationMetrics;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

@Configuration
public class RateLimiterConfig {

    @Bean
    public ChatRateLimiter chatRateLimiter(NotificationProperties props, NotificationMetrics metrics) {
        return new ChatRateLimiterImpl(props.rateLimit(), metrics);
    }

    public static class ChatRateLimiterImpl implements ChatRateLimiter {

        private final NotificationProperties.RateLimit config;
        private final Cache<Long, Bucket> chatBuckets;
        private final Bucket globalBucket;
        private final NotificationMetrics metrics;

        public ChatRateLimiterImpl(NotificationProperties.RateLimit config) {
            this(config, null);
        }

        public ChatRateLimiterImpl(NotificationProperties.RateLimit config, NotificationMetrics metrics) {
            this.config = config;
            this.metrics = metrics;
            this.globalBucket = Bucket.builder()
                    .addLimit(Bandwidth.simple(config.globalPerSecond(), Duration.ofSeconds(1)))
                    .build();
            Duration ttl = config.chatBucketTtl() != null ? config.chatBucketTtl() : Duration.ofHours(1);
            this.chatBuckets = Caffeine.newBuilder()
                    .expireAfterAccess(ttl)
                    .maximumSize(100_000)
                    .build();
        }

        @Override
        public void acquire(long chatId) {
            if (!config.enabled()) {
                return;
            }

            Bucket chatBucket = chatBuckets.get(chatId, id ->
                    Bucket.builder()
                            .addLimit(Bandwidth.simple(config.perChatPerSecond(), Duration.ofSeconds(1)))
                            .build()
            );

            boolean waited = false;
            try {
                if (!globalBucket.tryConsume(1)) {
                    waited = true;
                    globalBucket.asBlocking().consume(1);
                }
                if (!chatBucket.tryConsume(1)) {
                    waited = true;
                    chatBucket.asBlocking().consume(1);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted while waiting for a rate-limit permit", e);
            }

            if (waited && metrics != null) {
                metrics.incrementRateLimited();
            }
        }
    }
}