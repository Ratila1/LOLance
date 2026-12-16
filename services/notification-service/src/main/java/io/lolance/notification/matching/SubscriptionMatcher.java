package io.lolance.notification.matching;

import io.lolance.contracts.events.TradeExecuted;
import io.lolance.contracts.events.NewsPublished;
import io.lolance.notification.domain.*;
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
            case PRICE_CHANGE -> evaluatePriceChange(sub, event, prevPrice);
            case MY_TRADES -> evaluateMyTrades(sub, event);
            case NEWS -> Optional.empty(); // News handled separately
            case DAILY_DIGEST -> Optional.empty(); // Digest handled separately
        };
    }

    public static Optional<MatchResult> evaluateNews(Subscription sub, NewsEvent event) {
        if (!sub.active()) return Optional.empty();

        if (sub.type() != SubscriptionType.NEWS) return Optional.empty();

        // null ticker in subscription means wildcard (all tickers)
        if (sub.ticker() != null && !sub.ticker().equals(event.ticker())) {
            return Optional.empty();
        }

        String safeHeadline = HtmlUtils.htmlEscape(event.headline());
        String safeTicker = event.ticker() != null ? HtmlUtils.htmlEscape(event.ticker()) : "general";

        String text = switch (event.newsType()) {
            case BANNED -> "🚫 <b>%s</b> (%s) banned: %s".formatted(safeTicker, safeTicker, safeHeadline);
            case TRENDING -> "📈 <b>%s</b> (%s) trending: %s".formatted(safeTicker, safeTicker, safeHeadline);
            case MENTIONED -> "💬 <b>%s</b> (%s) mentioned: %s".formatted(safeTicker, safeTicker, safeHeadline);
        };

        return Optional.of(new MatchResult(text));
    }

    private static Optional<MatchResult> evaluatePriceAbove(Subscription sub, TradeEvent event, OptionalLong prevPrice) {
        if (sub.thresholdMinor() == null) return Optional.empty();
        if (event.kind() == TradeExecuted.TradeKind.DELISTING_SETTLEMENT) return Optional.empty();

        boolean crossed = prevPrice.isEmpty() ? false :
                prevPrice.getAsLong() < sub.thresholdMinor() && event.priceMinor() >= sub.thresholdMinor();

        if (!crossed) return Optional.empty();

        return Optional.of(new MatchResult(formatPriceAlert(sub.ticker(), event.priceMinor(), sub.thresholdMinor(), "above")));
    }

    private static Optional<MatchResult> evaluatePriceBelow(Subscription sub, TradeEvent event, OptionalLong prevPrice) {
        if (sub.thresholdMinor() == null) return Optional.empty();
        if (event.kind() == TradeExecuted.TradeKind.DELISTING_SETTLEMENT) return Optional.empty();

        boolean crossed = prevPrice.isEmpty() ? false :
                prevPrice.getAsLong() > sub.thresholdMinor() && event.priceMinor() <= sub.thresholdMinor();

        if (!crossed) return Optional.empty();

        return Optional.of(new MatchResult(formatPriceAlert(sub.ticker(), event.priceMinor(), sub.thresholdMinor(), "below")));
    }

    private static Optional<MatchResult> evaluatePriceChange(Subscription sub, TradeEvent event, OptionalLong prevPrice) {
        if (sub.thresholdMinor() == null) return Optional.empty();
        if (event.kind() == TradeExecuted.TradeKind.DELISTING_SETTLEMENT) return Optional.empty();
        if (prevPrice.isEmpty()) return Optional.empty();

        long changeBasisPoints = Math.abs((event.priceMinor() - prevPrice.getAsLong()) * 10000L / prevPrice.getAsLong());
        if (changeBasisPoints < sub.thresholdMinor()) return Optional.empty();

        String direction = event.priceMinor() > prevPrice.getAsLong() ? "up" : "down";
        return Optional.of(new MatchResult(
                String.format(Locale.ROOT,
                        "📊 <b>%s</b> (%s) moved %s %.2f%% (%.2f → %.2f HYP)",
                        sub.ticker(), sub.ticker(), direction,
                        changeBasisPoints / 100.0,
                        prevPrice.getAsLong() / 100.0,
                        event.priceMinor() / 100.0)
        ));
    }

    private static Optional<MatchResult> evaluateMyTrades(Subscription sub, TradeEvent event) {
        // Trigger for both buyer and seller, including DELISTING_SETTLEMENT
        return Optional.of(new MatchResult(
                String.format(Locale.ROOT,
                        "💰 Your %s filled: %d × %s @ %.2f HYP",
                        event.kind() == TradeExecuted.TradeKind.DELISTING_SETTLEMENT ? "delisting settlement" : "trade",
                        event.quantity(),
                        sub.ticker(),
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
}