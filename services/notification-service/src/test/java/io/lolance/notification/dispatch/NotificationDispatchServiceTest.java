package io.lolance.notification.dispatch;

import com.rabbitmq.client.Channel;
import io.lolance.notification.config.NotificationProperties;
import io.lolance.notification.digest.DigestContentBuilder;
import io.lolance.notification.domain.NotificationKind;
import io.lolance.notification.domain.SendNotification;
import io.lolance.notification.observability.LogMasker;
import io.lolance.notification.observability.NotificationMetrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NotificationDispatchServiceTest {

    @Mock
    SentNotificationRepository repository;
    @Mock
    ChatRateLimiter rateLimiter;
    @Mock
    NotificationSender sender;
    @Mock
    DlqRouter dlqRouter;
    @Mock
    DigestContentBuilder digestBuilder;
    @Mock
    Channel channel;

    private RetryRouter retryRouter;
    private NotificationDispatchService service;

    @BeforeEach
    void setUp() {
        var retryProps = new NotificationProperties.Retry(List.of(5000, 15000, 45000, 120000, 300000));
        var busProps = new NotificationProperties.Bus("notify.exchange", "notify.send", "notify.retry.exchange", "notify.dlq", "notify.digest.delay");
        var rateProps = new NotificationProperties.RateLimit(false, 1, 30, java.time.Duration.ofHours(1));
        var props = new NotificationProperties("log", null, null, rateProps, null, retryProps, busProps, null, null, null, null);

        var amqpTemplate = org.mockito.Mockito.mock(org.springframework.amqp.core.AmqpTemplate.class);
        retryRouter = org.mockito.Mockito.spy(new RetryRouter(amqpTemplate, props));
        var metrics = new NotificationMetrics(new SimpleMeterRegistry());
        service = new NotificationDispatchService(
                repository, rateLimiter, sender, retryRouter, dlqRouter, digestBuilder, props, metrics, new LogMasker());
    }

    @Test
    void unhandledExceptionRoutesToRetryAndAcksInsteadOfNackLoop() throws Exception {
        var msg = new SendNotification(
                "notif-1", UUID.randomUUID(), UUID.randomUUID(), 123L,
                NotificationKind.PRICE_ALERT, "hello", Instant.now(), 0);
        when(repository.statusOf("notif-1")).thenThrow(new RuntimeException("DB connection lost"));

        service.handle(msg, 0, null, "00-trace-span-01", channel, 42L);

        verify(retryRouter).publishToRetry(eq(msg), eq(0), eq("notify.send.retry.5s"), eq(0), eq("00-trace-span-01"));
        verify(channel).basicAck(42L, false);
        verifyNoInteractions(dlqRouter);
    }

    @Test
    void unhandledExceptionAtMaxAttemptsRoutesToDlqAndAcks() throws Exception {
        var msg = new SendNotification(
                "notif-2", UUID.randomUUID(), UUID.randomUUID(), 123L,
                NotificationKind.PRICE_ALERT, "hello", Instant.now(), 5);
        when(repository.statusOf("notif-2")).thenThrow(new RuntimeException("DB connection lost"));

        service.handle(msg, 5, null, "00-trace-span-01", channel, 99L);

        verify(repository).markFailedPermanent(eq(msg), eq(5), anyString(), eq(true));
        verify(dlqRouter).toDlq(eq(msg), eq("00-trace-span-01"));
        verify(channel).basicAck(99L, false);
    }

    @Test
    void xDeathCountOverridesZeroAttemptAndRoutesToDlqAtFive() throws Exception {
        var msg = new SendNotification(
                "notif-3", UUID.randomUUID(), UUID.randomUUID(), 123L,
                NotificationKind.PRICE_ALERT, "hello", Instant.now(), 0);
        when(repository.statusOf("notif-3")).thenThrow(new RuntimeException("Persistent error"));

        List<Map<String, Object>> xDeath = List.of(Map.of("count", 5L));
        service.handle(msg, 0, xDeath, null, channel, 7L);

        verify(dlqRouter).toDlq(eq(msg), eq(null));
        verify(channel).basicAck(7L, false);
    }
}
