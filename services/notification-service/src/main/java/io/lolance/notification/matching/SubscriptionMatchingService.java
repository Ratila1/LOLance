package io.lolance.notification.matching;

import io.lolance.notification.domain.NewsEvent;
import io.lolance.notification.domain.SendNotification;
import io.lolance.notification.domain.TradeEvent;

import java.util.List;
import java.util.OptionalLong;

public interface SubscriptionMatchingService {
    void onTrade(TradeEvent event, OptionalLong prevPrice);
    void onNews(NewsEvent event);
    List<SendNotification> matchTradeInTx(TradeEvent event, OptionalLong prevPrice);
    List<SendNotification> matchNewsInTx(NewsEvent event);
    void publishAll(List<SendNotification> notifications);
}