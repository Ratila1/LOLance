package io.lolance.notification.matching;

import io.lolance.contracts.events.NewsPublished;
import io.lolance.notification.domain.*;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class NewsMatcherTest {

    @Test
    void bannedNewsFormat() {
        var sub = new Subscription(UUID.randomUUID(), UUID.randomUUID(), SubscriptionType.NEWS, "STONKS", null, false, true);
        var event = new NewsEvent(UUID.randomUUID(), UUID.randomUUID(), "STONKS", NewsPublished.NewsType.BANNED, "Banned for spam", Instant.now());

        var result = SubscriptionMatcher.evaluateNews(sub, event);
        assertThat(result).isPresent();
        assertThat(result.get().text()).contains("🚫 <b>STONKS</b> (STONKS) banned: Banned for spam");
    }

    @Test
    void trendingNewsFormat() {
        var sub = new Subscription(UUID.randomUUID(), UUID.randomUUID(), SubscriptionType.NEWS, "STONKS", null, false, true);
        var event = new NewsEvent(UUID.randomUUID(), UUID.randomUUID(), "STONKS", NewsPublished.NewsType.TRENDING, "Going viral!", Instant.now());

        var result = SubscriptionMatcher.evaluateNews(sub, event);
        assertThat(result).isPresent();
        assertThat(result.get().text()).contains("📈 <b>STONKS</b> (STONKS) trending: Going viral!");
    }

    @Test
    void mentionedNewsFormat() {
        var sub = new Subscription(UUID.randomUUID(), UUID.randomUUID(), SubscriptionType.NEWS, "STONKS", null, false, true);
        var event = new NewsEvent(UUID.randomUUID(), UUID.randomUUID(), "STONKS", NewsPublished.NewsType.MENTIONED, "Mentioned in article", Instant.now());

        var result = SubscriptionMatcher.evaluateNews(sub, event);
        assertThat(result).isPresent();
        assertThat(result.get().text()).contains("💬 <b>STONKS</b> (STONKS) mentioned: Mentioned in article");
    }

    @Test
    void inactiveSubscriptionReturnsEmpty() {
        var sub = new Subscription(UUID.randomUUID(), UUID.randomUUID(), SubscriptionType.NEWS, "STONKS", null, false, false);
        var event = new NewsEvent(UUID.randomUUID(), UUID.randomUUID(), "STONKS", NewsPublished.NewsType.TRENDING, "News", Instant.now());

        assertThat(SubscriptionMatcher.evaluateNews(sub, event)).isEmpty();
    }

    @Test
    void wrongTypeReturnsEmpty() {
        var sub = new Subscription(UUID.randomUUID(), UUID.randomUUID(), SubscriptionType.PRICE_ABOVE, "STONKS", 15000L, false, true);
        var event = new NewsEvent(UUID.randomUUID(), UUID.randomUUID(), "STONKS", NewsPublished.NewsType.TRENDING, "News", Instant.now());

        assertThat(SubscriptionMatcher.evaluateNews(sub, event)).isEmpty();
    }
}