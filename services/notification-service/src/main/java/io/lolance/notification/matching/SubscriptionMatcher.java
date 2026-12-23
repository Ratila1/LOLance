package io.lolance.notification.matching;

import io.lolance.contracts.events.TradeExecuted;
import io.lolance.notification.domain.MatchResult;
import io.lolance.notification.domain.NewsEvent;
import io.lolance.notification.domain.Subscription;
import io.lolance.notification.domain.SubscriptionType;
import io.lolance.notification.domain.TradeEvent;
import org.springframework.web.util.HtmlUtils;

import java.util.Locale;
import java.util.Optional;
import java.util.OptionalLong;

public final class SubscriptionMatcher {

    private SubscriptionMatcher() {}

    public static Optional<MatchResult> evaluateTrade(Subscription sub, TradeEvent event, OptionalLong prevPrice) {
        if (!sub.active()) return Optional.empty();

        return switch (sub.type()) {
            case PRICE_ABOVE -> evaluatePriceAbove(sub, event, prevPrice);
            case PRICE_BELOW -> evaluatePriceBelow(sub, event, prevPrice);
            case MY_TRADES -> evaluateMyTrades(sub, event);
            case MARKET_PRICE_ABOVE, MARKET_PRICE_BELOW, NEWS, DAILY_DIGEST -> Optional.empty();
        };
    }

    public static Optional<MatchResult> evaluateMarketPrice(Subscription sub, String ticker, long currentPriceMinor, OptionalLong prevPrice) {
        if (!sub.active()) return Optional.empty();
        if (sub.thresholdMinor() == null) return Optional.empty();
        if (sub.ticker() == null || !sub.ticker().equals(ticker)) return Optional.empty();
        if (prevPrice.isEmpty()) return Optional.empty();

        long prev = prevPrice.getAsLong();
        long threshold = sub.thresholdMinor();

        return switch (sub.type()) {
            case MARKET_PRICE_ABOVE -> {
                if (prev < threshold && currentPriceMinor >= threshold) {
                    yield Optional.of(new MatchResult(formatMarketPriceAlert(sub.ticker(), currentPriceMinor, threshold, "above")));
                }
                yield Optional.empty();
            }
            case MARKET_PRICE_BELOW -> {
                if (prev > threshold && currentPriceMinor <= threshold) {
                    yield Optional.of(new MatchResult(formatMarketPriceAlert(sub.ticker(), currentPriceMinor, threshold, "below")));
                }
                yield Optional.empty();
            }
            case PRICE_ABOVE, PRICE_BELOW, MY_TRADES, NEWS, DAILY_DIGEST -> Optional.empty();
        };
    }

    public static Optional<MatchResult> evaluateNews(Subscription sub, NewsEvent event) {
        if (!sub.active()) return Optional.empty();
        if (sub.type() != SubscriptionType.NEWS) return Optional.empty();

        // null ticker in subscription means wildcard (all news including general news with event.ticker == null)
        // non-null ticker in subscription matches only when event.ticker equals sub.ticker
        if (sub.ticker() != null && !sub.ticker().equals(event.ticker())) {
            return Optional.empty();
        }

        String safeHeadline = HtmlUtils.htmlEscape(event.headline());
        String safeTicker = event.ticker() != null ? HtmlUtils.htmlEscape(event.ticker()) : "general";

        String text = switch (event.newsType()) {
            case BANNED -> "🚫 <b>%s</b> banned: %s".formatted(safeTicker, safeHeadline);
            case TRENDING -> "📈 <b>%s</b> trending: %s".formatted(safeTicker, safeHeadline);
            case MENTIONED -> "💬 <b>%s</b> mentioned: %s".formatted(safeTicker, safeHeadline);
        };

        return Optional.of(new MatchResult(text));
    }

    private static Optional<MatchResult> evaluatePriceAbove(Subscription sub, TradeEvent event, OptionalLong prevPrice) {
        if (sub.thresholdMinor() == null) return Optional.empty();
        if (event.kind() == TradeExecuted.TradeKind.DELISTING_SETTLEMENT) return Optional.empty();
        if (sub.ticker() == null || !sub.ticker().equals(event.ticker())) return Optional.empty();

        boolean crossed = prevPrice.isPresent()
                && prevPrice.getAsLong() < sub.thresholdMinor()
                && event.priceMinor() >= sub.thresholdMinor();

        if (!crossed) return Optional.empty();

        return Optional.of(new MatchResult(formatPriceAlert(sub.ticker(), event.priceMinor(), sub.thresholdMinor(), "above")));
    }

    private static Optional<MatchResult> evaluatePriceBelow(Subscription sub, TradeEvent event, OptionalLong prevPrice) {
        if (sub.thresholdMinor() == null) return Optional.empty();
        if (event.kind() == TradeExecuted.TradeKind.DELISTING_SETTLEMENT) return Optional.empty();
        if (sub.ticker() == null || !sub.ticker().equals(event.ticker())) return Optional.empty();

        boolean crossed = prevPrice.isPresent()
                && prevPrice.getAsLong() > sub.thresholdMinor()
                && event.priceMinor() <= sub.thresholdMinor();

        if (!crossed) return Optional.empty();

        return Optional.of(new MatchResult(formatPriceAlert(sub.ticker(), event.priceMinor(), sub.thresholdMinor(), "below")));
    }

    private static Optional<MatchResult> evaluateMyTrades(Subscription sub, TradeEvent event) {
        if (!sub.playerId().equals(event.buyerId()) && !sub.playerId().equals(event.sellerId())) {
            return Optional.empty();
        }
        if (sub.ticker() != null && !sub.ticker().equals(event.ticker())) {
            return Optional.empty();
        }

        return Optional.of(new MatchResult(
                String.format(Locale.ROOT,
                        "💰 Your %s filled: %d × $%s @ %.2f HYP",
                        event.kind() == TradeExecuted.TradeKind.DELISTING_SETTLEMENT ? "delisting settlement" : "trade",
                        event.quantity(),
                        HtmlUtils.htmlEscape(event.ticker()),
                        event.priceMinor() / 100.0)
        ));
    }

    private static String formatPriceAlert(String ticker, long currentMinor, long thresholdMinor, String direction) {
        return String.format(Locale.ROOT,
                "$%s %s %.2f HYP: now %.2f HYP",
                HtmlUtils.htmlEscape(ticker),
                direction,
                thresholdMinor / 100.0,
                currentMinor / 100.0
        );
    }

    private static String formatMarketPriceAlert(String ticker, long currentMinor, long thresholdMinor, String direction) {
        return String.format(Locale.ROOT,
                "📊 Market price of $%s %s %.2f HYP: now %.2f HYP",
                HtmlUtils.htmlEscape(ticker),
                direction,
                thresholdMinor / 100.0,
                currentMinor / 100.0
        );
    }
}
