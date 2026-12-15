package io.lolance.notification.matching;

import io.lolance.notification.domain.TradeEvent;
import io.lolance.notification.domain.NewsEvent;

import java.util.OptionalLong;

public interface SubscriptionMatchingService {
    void onTrade(TradeEvent event, OptionalLong prevPrice);
    void onNews(NewsEvent event);
}