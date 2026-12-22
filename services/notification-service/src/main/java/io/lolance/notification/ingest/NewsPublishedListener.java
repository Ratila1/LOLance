package io.lolance.notification.ingest;

import io.lolance.contracts.Topics;
import io.lolance.contracts.events.NewsPublished;
import io.lolance.notification.domain.NewsEvent;
import io.lolance.notification.matching.SubscriptionMatchingService;
import io.lolance.notification.observability.MdcFilter;
import io.lolance.notification.observability.NotificationMetrics;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Component;

@Component
public class NewsPublishedListener {

    private static final Logger log = LoggerFactory.getLogger(NewsPublishedListener.class);

    private final SubscriptionMatchingService matchingService;
    private final NotificationMetrics metrics;

    public NewsPublishedListener(SubscriptionMatchingService matchingService, NotificationMetrics metrics) {
        this.matchingService = matchingService;
        this.metrics = metrics;
    }

    @KafkaListener(topics = "${notification.kafka.topics.news}", groupId = "notification-service")
    public void onNews(@Payload NewsPublished event,
                       @Header(name = "event-type", required = false) String eventType,
                       @Header(name = "traceparent", required = false) String traceparent) {
        if (eventType != null && !"NewsPublished".equals(eventType)) {
            log.debug("Ignoring unknown event-type: {}", eventType);
            return;
        }
        metrics.incrementKafkaConsumed(Topics.NEWS);
        MdcFilter.syncTraceMdc(traceparent);
        if (event.ticker() != null) {
            MDC.put("ticker", event.ticker());
        }
        try {
            var newsEvent = new NewsEvent(
                    event.eventId(),
                    event.newsId(),
                    event.ticker(),
                    event.newsType(),
                    event.headline(),
                    event.publishedAt()
            );

            matchingService.onNews(newsEvent);
        } finally {
            MDC.remove("ticker");
            MdcFilter.clearTraceMdc();
        }
    }
}
