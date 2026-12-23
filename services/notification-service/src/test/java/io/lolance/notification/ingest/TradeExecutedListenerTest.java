package io.lolance.notification.ingest;

import io.lolance.contracts.events.TradeExecuted;
import io.lolance.notification.dispatch.NotificationPublisher;
import io.lolance.notification.dispatch.SentNotificationRepository;
import io.lolance.notification.domain.NotificationKind;
import io.lolance.notification.domain.SendNotification;
import io.lolance.notification.matching.DailyStatsService;
import io.lolance.notification.matching.LastPriceService;
import io.lolance.notification.matching.ProcessedTradeStatsService;
import io.lolance.notification.matching.SubscriptionMatchingService;
import io.lolance.notification.matching.SubscriptionMatchingServiceImpl;
import io.lolance.notification.observability.LogMasker;
import io.lolance.notification.observability.NotificationMetrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.lolance.notification.observability.NotificationMetrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.OptionalLong;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TradeExecutedListenerTest {

    @Mock
    ProcessedTradeStatsService processedTradeStats;
    @Mock
    DailyStatsService dailyStats;
    @Mock
    LastPriceService lastPrice;
    @Mock
    SubscriptionMatchingService matchingService;

    @Test
    void publishesNotificationsOnlyAfterTransactionCommits() {
        TransactionTemplate txTemplate = new TransactionTemplate() {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                return action.doInTransaction(mock(TransactionStatus.class));
            }
        };
        var txSpy = org.mockito.Mockito.spy(txTemplate);
        var metrics = new NotificationMetrics(new SimpleMeterRegistry());
        var listener = new TradeExecutedListener(
                processedTradeStats, dailyStats, lastPrice, matchingService, txSpy, metrics);

        var event = new TradeExecuted(
                UUID.randomUUID(), Instant.now(), 1, UUID.randomUUID(), 1L,
                "STONKS", 1000L, 2L, UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), TradeExecuted.TradeKind.MATCH);
        var notification = new SendNotification(
                "n1", UUID.randomUUID(), event.buyerId(), 123L,
                NotificationKind.PRICE_ALERT, "alert", Instant.now(), 0);

        when(processedTradeStats.markIfNew(event.eventId())).thenReturn(true);
        when(lastPrice.prevAndSet("STONKS", 1000L)).thenReturn(OptionalLong.of(900L));
        when(matchingService.matchTradeInTx(any(), any())).thenReturn(List.of(notification));

        listener.onTrade(event, "TradeExecuted", null);

        InOrder order = inOrder(txSpy, matchingService);
        order.verify(txSpy).execute(any());
        order.verify(matchingService).publishAll(List.of(notification));
    }

    @Test
    void publishAllSwallowsBrokerFailureWithoutThrowing() {
        var publisher = mock(NotificationPublisher.class);
        var impl = new SubscriptionMatchingServiceImpl(
                mock(DSLContext.class),
                mock(SentNotificationRepository.class),
                publisher,
                mock(TransactionTemplate.class),
                new LogMasker(),
                null,
                new NotificationMetrics(new SimpleMeterRegistry())
        );
        var notification = new SendNotification(
                "n2", UUID.randomUUID(), UUID.randomUUID(), 123L,
                NotificationKind.PRICE_ALERT, "alert", Instant.now(), 0);
        doThrow(new RuntimeException("RabbitMQ down")).when(publisher).publish(notification);

        assertThatCode(() -> impl.publishAll(List.of(notification))).doesNotThrowAnyException();
    }
}
