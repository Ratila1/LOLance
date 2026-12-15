package io.lolance.notification.ingest;

import io.lolance.contracts.events.TradeExecuted;
import io.lolance.notification.domain.TradeEvent;
import io.lolance.notification.matching.DailyStatsService;
import io.lolance.notification.matching.LastPriceService;
import io.lolance.notification.matching.ProcessedTradeStatsService;
import io.lolance.notification.matching.SubscriptionMatchingService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Component;

import java.util.OptionalLong;

@Component
public class TradeExecutedListener {

    private static final Logger log = LoggerFactory.getLogger(TradeExecutedListener.class);
    private static final String SYSTEM_PLAYER_ID = "00000000-0000-0000-0000-000000000001";

    private final ProcessedTradeStatsService processedTradeStats;
    private final DailyStatsService dailyStats;
    private final LastPriceService lastPrice;
    private final SubscriptionMatchingService matchingService;

    public TradeExecutedListener(ProcessedTradeStatsService processedTradeStats,
                                 DailyStatsService dailyStats,
                                 LastPriceService lastPrice,
                                 SubscriptionMatchingService matchingService) {
        this.processedTradeStats = processedTradeStats;
        this.dailyStats = dailyStats;
        this.lastPrice = lastPrice;
        this.matchingService = matchingService;
    }

    @KafkaListener(topics = "${notification.kafka.topics.trades}", groupId = "notification-service")
    public void onTrade(@Payload TradeExecuted event,
                        @Header("event-type") String eventType,
                        @Header("traceparent") String traceparent) {
        if (!"TradeExecuted".equals(eventType)) {
            log.debug("Ignoring unknown event-type: {}", eventType);
            return;
        }

        // Idempotency check
        if (!processedTradeStats.markIfNew(event.eventId())) {
            log.debug("Duplicate trade event ignored: {}", event.eventId());
            return;
        }

        var tradeEvent = new TradeEvent(
                event.eventId(),
                event.tradeId(),
                event.ticker(),
                event.priceMinor(),
                event.quantity(),
                event.buyerId(),
                event.sellerId(),
                event.buyOrderId(),
                event.sellOrderId(),
                event.kind(),
                event.occurredAt()
        );

        // Update daily stats (excludes SYSTEM player)
        if (!event.buyerId().toString().equals(SYSTEM_PLAYER_ID)) {
            dailyStats.apply(tradeEvent);
        }

        // Update last price only for MATCH trades
        OptionalLong prevPrice = OptionalLong.empty();
        if (event.kind() == TradeExecuted.TradeKind.MATCH) {
            prevPrice = lastPrice.prevAndSet(event.ticker(), event.priceMinor());
        }

        // Delegate to matching service for subscription evaluation
        matchingService.onTrade(tradeEvent, prevPrice);
    }
}