package io.lolance.notification.market;

import io.lolance.notification.config.NotificationProperties;
import io.lolance.notification.domain.SendNotification;
import io.lolance.notification.matching.LastMarketPriceService;
import io.lolance.notification.matching.SubscriptionMatchingService;
import io.lolance.notification.observability.LogMasker;
import io.lolance.notification.observability.NotificationMetrics;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

@Component
public class MarketPricePoller {

    private static final Logger log = LoggerFactory.getLogger(MarketPricePoller.class);

    private final MarketDataQuotesClient quotesClient;
    private final LastMarketPriceService lastMarketPriceService;
    private final SubscriptionMatchingService matchingService;
    private final TransactionTemplate transactionTemplate;
    private final NotificationProperties props;
    private final NotificationMetrics metrics;
    private final LogMasker logMasker;
    private final Clock clock;
    private final AtomicBoolean running = new AtomicBoolean(false);

    public MarketPricePoller(MarketDataQuotesClient quotesClient,
                             LastMarketPriceService lastMarketPriceService,
                             SubscriptionMatchingService matchingService,
                             TransactionTemplate transactionTemplate,
                             NotificationProperties props,
                             NotificationMetrics metrics,
                             LogMasker logMasker,
                             Clock clock) {
        this.quotesClient = quotesClient;
        this.lastMarketPriceService = lastMarketPriceService;
        this.matchingService = matchingService;
        this.transactionTemplate = transactionTemplate;
        this.props = props;
        this.metrics = metrics;
        this.logMasker = logMasker;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${notification.market-price.poll-interval:5s}")
    public void scheduledPoll() {
        if (!isEnabled()) {
            return;
        }
        pollOnce();
    }

    public void pollOnce() {
        pollOnce(clock.instant());
    }

    public void pollOnce(Instant now) {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        try {
            List<MarketQuote> quotes;
            try {
                quotes = quotesClient.fetchQuotes();
            } catch (Exception ex) {
                metrics.incrementMarketPricePollErrors();
                log.warn("Failed to fetch market quotes: {}", logMasker.mask(ex.getMessage()));
                return;
            }

            if (quotes != null) {
                for (MarketQuote quote : quotes) {
                    if (quote == null || quote.ticker() == null || quote.ticker().isBlank() || quote.fairPriceMinor() <= 0) {
                        continue;
                    }
                    try {
                        List<SendNotification> toPublish = transactionTemplate.execute(status -> {
                            var update = lastMarketPriceService.prevAndSet(quote.ticker(), quote.fairPriceMinor());
                            if (!update.changed() || update.prevPrice().isEmpty()) {
                                return List.of();
                            }
                            return matchingService.matchMarketPriceInTx(
                                    quote.ticker(), quote.fairPriceMinor(), update.prevPrice(), now);
                        });
                        matchingService.publishAll(toPublish);
                    } catch (Exception ex) {
                        metrics.incrementMarketPricePollErrors();
                        log.warn("Failed to process market quote for {}: {}", quote.ticker(), logMasker.mask(ex.getMessage()));
                    }
                }
            }

            metrics.incrementMarketPricePolls();
        } finally {
            running.set(false);
        }
    }

    private boolean isEnabled() {
        return props.marketPrice() != null && props.marketPrice().enabled();
    }
}
