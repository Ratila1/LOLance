package io.lolance.notification.matching;

import io.lolance.contracts.events.NewsPublished;
import io.lolance.contracts.events.TradeExecuted;
import io.lolance.notification.domain.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.time.Instant;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class SubscriptionMatcherTest {

    private static final UUID PLAYER_ID = UUID.randomUUID();
    private static final String TICKER = "STONKS";

    static Stream<Object[]> crossings() {
        return Stream.of(
                // (prev, current, threshold, expected)
                new Object[]{null, 16000L, 15000L, false},  // first trade - no crossing
                new Object[]{14000L, 15000L, 15000L, true},   // crosses up exactly at threshold
                new Object[]{14000L, 16000L, 15000L, true},   // crosses up above threshold
                new Object[]{16000L, 17000L, 15000L, false},  // already above, no crossing
                new Object[]{16000L, 15000L, 15000L, false},  // crosses down at threshold (not up)
                new Object[]{16000L, 14000L, 15000L, false}   // crosses down below threshold (not up)
        );
    }

    @ParameterizedTest
    @MethodSource("crossings")
    void priceAboveFiresOnlyOnUpwardCrossing(Long prev, long current, long threshold, boolean expected) {
        var sub = new Subscription(UUID.randomUUID(), PLAYER_ID, SubscriptionType.PRICE_ABOVE, TICKER, threshold, false, true);
        var event = tradeEvent(current, prev != null ? OptionalLong.of(prev) : OptionalLong.empty());

        var result = SubscriptionMatcher.evaluateTrade(sub, event, prev != null ? OptionalLong.of(prev) : OptionalLong.empty());

        assertThat(result.isPresent()).isEqualTo(expected);
    }

    @Test
    void priceBelowFiresOnlyOnDownwardCrossing() {
        var sub = new Subscription(UUID.randomUUID(), PLAYER_ID, SubscriptionType.PRICE_BELOW, TICKER, 15000L, false, true);

        // First trade - no crossing
        var event1 = tradeEvent(16000L, OptionalLong.empty());
        assertThat(SubscriptionMatcher.evaluateTrade(sub, event1, OptionalLong.empty())).isEmpty();

        // Cross down through threshold
        var event2 = tradeEvent(14000L, OptionalLong.of(16000L));
        var result = SubscriptionMatcher.evaluateTrade(sub, event2, OptionalLong.of(16000L));
        assertThat(result).isPresent();
        assertThat(result.get().text()).contains("below");

        // Already below - no crossing
        var event3 = tradeEvent(13000L, OptionalLong.of(14000L));
        assertThat(SubscriptionMatcher.evaluateTrade(sub, event3, OptionalLong.of(14000L))).isEmpty();
    }

    @Test
    void myTradesWithNullTickerFiresOnlyForParticipant() {
        var sub = new Subscription(UUID.randomUUID(), PLAYER_ID, SubscriptionType.MY_TRADES, null, null, false, true);

        var participantEvent = new TradeEvent(
                UUID.randomUUID(), UUID.randomUUID(), TICKER, 16000L, 5L,
                PLAYER_ID, UUID.randomUUID(), null, null,
                TradeExecuted.TradeKind.MATCH, Instant.now()
        );
        var result = SubscriptionMatcher.evaluateTrade(sub, participantEvent, OptionalLong.empty());
        assertThat(result).isPresent();
        assertThat(result.get().text()).contains("$STONKS");

        var strangerEvent = new TradeEvent(
                UUID.randomUUID(), UUID.randomUUID(), TICKER, 16000L, 5L,
                UUID.randomUUID(), UUID.randomUUID(), null, null,
                TradeExecuted.TradeKind.MATCH, Instant.now()
        );
        assertThat(SubscriptionMatcher.evaluateTrade(sub, strangerEvent, OptionalLong.empty())).isEmpty();
    }

    @Test
    void priceSubscriptionsIgnoreDelistingSettlement() {
        var sub = new Subscription(UUID.randomUUID(), PLAYER_ID, SubscriptionType.PRICE_ABOVE, TICKER, 15000L, false, true);

        var event = new TradeEvent(
                UUID.randomUUID(), UUID.randomUUID(), TICKER, 16000L, 10L,
                UUID.randomUUID(), UUID.randomUUID(), null, null,
                TradeExecuted.TradeKind.DELISTING_SETTLEMENT, Instant.now()
        );

        assertThat(SubscriptionMatcher.evaluateTrade(sub, event, OptionalLong.of(14000L))).isEmpty();
    }

    @Test
    void myTradesFiresForBuyerAndSellerIncludingDelistingSettlement() {
        var sub = new Subscription(UUID.randomUUID(), PLAYER_ID, SubscriptionType.MY_TRADES, TICKER, null, false, true);

        // Normal MATCH trade (player is buyer)
        var event1 = new TradeEvent(
                UUID.randomUUID(), UUID.randomUUID(), TICKER, 15000L, 10L,
                PLAYER_ID, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                TradeExecuted.TradeKind.MATCH, Instant.now()
        );
        assertThat(SubscriptionMatcher.evaluateTrade(sub, event1, OptionalLong.empty())).isPresent();

        // DELISTING_SETTLEMENT (player is seller)
        var event2 = new TradeEvent(
                UUID.randomUUID(), UUID.randomUUID(), TICKER, 1000L, 100L,
                UUID.randomUUID(), PLAYER_ID, null, null,
                TradeExecuted.TradeKind.DELISTING_SETTLEMENT, Instant.now()
        );
        assertThat(SubscriptionMatcher.evaluateTrade(sub, event2, OptionalLong.empty())).isPresent();
    }

    @Test
    void newsWithNullTickerReachesOnlyNullTickerSubscriptions() {
        var subWildcard = new Subscription(UUID.randomUUID(), PLAYER_ID, SubscriptionType.NEWS, null, null, false, true);
        var subSpecific = new Subscription(UUID.randomUUID(), PLAYER_ID, SubscriptionType.NEWS, "OTHER", null, false, true);

        var event = new NewsEvent(UUID.randomUUID(), UUID.randomUUID(), null, NewsPublished.NewsType.TRENDING, "General news", Instant.now());

        assertThat(SubscriptionMatcher.evaluateNews(subWildcard, event)).isPresent();
        assertThat(SubscriptionMatcher.evaluateNews(subSpecific, event)).isEmpty();
    }

    @Test
    void newsWithTickerReachesExactlyMatchingAndWildcardSubscriptions() {
        var subWildcard = new Subscription(UUID.randomUUID(), PLAYER_ID, SubscriptionType.NEWS, null, null, false, true);
        var subMatching = new Subscription(UUID.randomUUID(), PLAYER_ID, SubscriptionType.NEWS, "STONKS", null, false, true);
        var subOther = new Subscription(UUID.randomUUID(), PLAYER_ID, SubscriptionType.NEWS, "OTHER", null, false, true);

        var event = new NewsEvent(UUID.randomUUID(), UUID.randomUUID(), "STONKS", NewsPublished.NewsType.TRENDING, "STONKS news", Instant.now());

        assertThat(SubscriptionMatcher.evaluateNews(subWildcard, event)).isPresent();
        assertThat(SubscriptionMatcher.evaluateNews(subMatching, event)).isPresent();
        assertThat(SubscriptionMatcher.evaluateNews(subOther, event)).isEmpty();
    }

    @Test
    void oneShotIsJustAPostConditionNotAMatcherConcern() {
        // oneShot flag is handled by the service, not the matcher
        var sub = new Subscription(UUID.randomUUID(), PLAYER_ID, SubscriptionType.PRICE_ABOVE, TICKER, 15000L, true, true);
        var event = tradeEvent(16000L, OptionalLong.of(14000L));

        var result = SubscriptionMatcher.evaluateTrade(sub, event, OptionalLong.of(14000L));
        assertThat(result).isPresent(); // matcher doesn't care about oneShot
    }

    @Test
    void dynamicHeadlineAndTickerAreHtmlEscaped() {
        var sub = new Subscription(UUID.randomUUID(), PLAYER_ID, SubscriptionType.NEWS, "STONKS", null, false, true);

        var event = new NewsEvent(
                UUID.randomUUID(), UUID.randomUUID(), "STONKS", NewsPublished.NewsType.TRENDING,
                "<script>alert('xss')</script> & \"quotes\"", Instant.now()
        );

        var result = SubscriptionMatcher.evaluateNews(sub, event);
        assertThat(result).isPresent();
        String text = result.get().text();
        assertThat(text).contains("&lt;script&gt;alert(&#39;xss&#39;)&lt;/script&gt;");
        assertThat(text).contains("&amp; &quot;quotes&quot;");
    }

    @ParameterizedTest
    @MethodSource("crossings")
    void marketPriceAboveFiresOnlyOnUpwardCrossing(Long prev, long current, long threshold, boolean expected) {
        var sub = new Subscription(UUID.randomUUID(), PLAYER_ID, SubscriptionType.MARKET_PRICE_ABOVE, TICKER, threshold, false, true);

        var result = SubscriptionMatcher.evaluateMarketPrice(
                sub, TICKER, current, prev != null ? OptionalLong.of(prev) : OptionalLong.empty());

        assertThat(result.isPresent()).isEqualTo(expected);
        if (expected) {
            assertThat(result.get().text()).startsWith("📊 Market price of $STONKS above ");
        }
    }

    static Stream<Object[]> downwardCrossings() {
        return Stream.of(
                new Object[]{null, 14000L, 15000L, false},
                new Object[]{16000L, 15000L, 15000L, true},
                new Object[]{16000L, 14000L, 15000L, true},
                new Object[]{14000L, 13000L, 15000L, false},
                new Object[]{14000L, 16000L, 15000L, false}
        );
    }

    @ParameterizedTest
    @MethodSource("downwardCrossings")
    void marketPriceBelowFiresOnlyOnDownwardCrossing(Long prev, long current, long threshold, boolean expected) {
        var sub = new Subscription(UUID.randomUUID(), PLAYER_ID, SubscriptionType.MARKET_PRICE_BELOW, TICKER, threshold, false, true);

        var result = SubscriptionMatcher.evaluateMarketPrice(
                sub, TICKER, current, prev != null ? OptionalLong.of(prev) : OptionalLong.empty());

        assertThat(result.isPresent()).isEqualTo(expected);
        if (expected) {
            assertThat(result.get().text()).startsWith("📊 Market price of $STONKS below ");
        }
    }

    @Test
    void tradeAndMarketEvaluatorsAreStrictlyIsolated() {
        var marketAbove = new Subscription(UUID.randomUUID(), PLAYER_ID, SubscriptionType.MARKET_PRICE_ABOVE, TICKER, 15000L, false, true);
        var marketBelow = new Subscription(UUID.randomUUID(), PLAYER_ID, SubscriptionType.MARKET_PRICE_BELOW, TICKER, 15000L, false, true);
        assertThat(SubscriptionMatcher.evaluateTrade(marketAbove, tradeEvent(16000L, OptionalLong.of(14000L)), OptionalLong.of(14000L))).isEmpty();
        assertThat(SubscriptionMatcher.evaluateTrade(marketBelow, tradeEvent(14000L, OptionalLong.of(16000L)), OptionalLong.of(16000L))).isEmpty();

        for (SubscriptionType type : java.util.List.of(
                SubscriptionType.PRICE_ABOVE,
                SubscriptionType.PRICE_BELOW,
                SubscriptionType.MY_TRADES,
                SubscriptionType.NEWS,
                SubscriptionType.DAILY_DIGEST)) {
            var sub = new Subscription(UUID.randomUUID(), PLAYER_ID, type, TICKER, 15000L, false, true);
            assertThat(SubscriptionMatcher.evaluateMarketPrice(sub, TICKER, 16000L, OptionalLong.of(14000L))).isEmpty();
        }
    }

    @Test
    void marketPriceEscapesHtmlInTicker() {
        var sub = new Subscription(UUID.randomUUID(), PLAYER_ID, SubscriptionType.MARKET_PRICE_ABOVE, "<XSS>", 15000L, false, true);
        var result = SubscriptionMatcher.evaluateMarketPrice(sub, "<XSS>", 16000L, OptionalLong.of(14000L));
        assertThat(result).isPresent();
        assertThat(result.get().text()).isEqualTo("📊 Market price of $&lt;XSS&gt; above 150.00 HYP: now 160.00 HYP");
    }

    private TradeEvent tradeEvent(long priceMinor, OptionalLong prevPrice) {
        return new TradeEvent(
                UUID.randomUUID(), UUID.randomUUID(), TICKER, priceMinor, 10L,
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                TradeExecuted.TradeKind.MATCH, Instant.now()
        );
    }
}