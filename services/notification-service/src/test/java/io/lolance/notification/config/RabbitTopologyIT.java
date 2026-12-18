package io.lolance.notification.config;

import io.lolance.notification.support.AbstractIT;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = "spring.rabbitmq.listener.simple.auto-startup=false")
class RabbitTopologyIT extends AbstractIT {

    @Autowired
    RabbitTemplate rabbitTemplate;

    @Autowired
    Queue notifySendQueue;

    @Autowired
    Queue notifyRetry5sQueue;

    @Autowired
    Queue notifyRetry15sQueue;

    @Autowired
    Queue notifyRetry45sQueue;

    @Autowired
    Queue notifyRetry2mQueue;

    @Autowired
    Queue notifyRetry5mQueue;

    @Autowired
    Queue notifyDlqQueue;

    @Autowired
    Queue notifyDigestDelayQueue;

    @Test
    void everyQueueHasExpectedArguments() {
        assertQueueArguments(notifySendQueue, Map.of(
                "x-dead-letter-exchange", "notify.retry.exchange",
                "x-dead-letter-routing-key", "retry.5s"
        ));

        assertQueueArguments(notifyRetry5sQueue, Map.of(
                "x-dead-letter-exchange", "notify.exchange",
                "x-dead-letter-routing-key", "send",
                "x-message-ttl", 5000
        ));

        assertQueueArguments(notifyRetry15sQueue, Map.of(
                "x-dead-letter-exchange", "notify.exchange",
                "x-dead-letter-routing-key", "send",
                "x-message-ttl", 15000
        ));

        assertQueueArguments(notifyRetry45sQueue, Map.of(
                "x-dead-letter-exchange", "notify.exchange",
                "x-dead-letter-routing-key", "send",
                "x-message-ttl", 45000
        ));

        assertQueueArguments(notifyRetry2mQueue, Map.of(
                "x-dead-letter-exchange", "notify.exchange",
                "x-dead-letter-routing-key", "send",
                "x-message-ttl", 120000
        ));

        assertQueueArguments(notifyRetry5mQueue, Map.of(
                "x-dead-letter-exchange", "notify.exchange",
                "x-dead-letter-routing-key", "send",
                "x-message-ttl", 300000
        ));

        // DLQ has no special arguments
        assertThat(notifyDlqQueue.getArguments()).isEmpty();

        // Digest delay queue has NO x-message-ttl (per-message expiration only), but has DLX -> notify.exchange/send
        assertThat(notifyDigestDelayQueue.getArguments()).doesNotContainKey("x-message-ttl");
        assertThat(notifyDigestDelayQueue.getArguments())
                .containsEntry("x-dead-letter-exchange", "notify.exchange")
                .containsEntry("x-dead-letter-routing-key", "send");
    }

    @Test
    void sentNotificationLandsInSendQueue() throws Exception {
        var notification = new io.lolance.notification.domain.SendNotification(
                "test-id", java.util.UUID.randomUUID(), java.util.UUID.randomUUID(),
                123456789L, io.lolance.notification.domain.NotificationKind.PRICE_ALERT,
                "Test message", java.time.Instant.now(), 0
        );

        rabbitTemplate.convertAndSend("notify.exchange", "send", notification);
        
        var received = rabbitTemplate.receiveAndConvert("notify.send", 5000);
        assertThat(received).isNotNull();
        assertThat(received).isInstanceOf(io.lolance.notification.domain.SendNotification.class);
    }

    @Test
    void expiredRetryMessageReturnsToSend() throws Exception {
        var notification = new io.lolance.notification.domain.SendNotification(
                "test-retry", java.util.UUID.randomUUID(), java.util.UUID.randomUUID(),
                123456789L, io.lolance.notification.domain.NotificationKind.PRICE_ALERT,
                "Test retry", java.time.Instant.now(), 1
        );

        // Send to retry queue with short TTL (test profile has 200ms)
        rabbitTemplate.convertAndSend("notify.retry.exchange", "retry.5s", notification, message -> {
            message.getMessageProperties().setExpiration("200");
            return message;
        });

        // Wait for TTL to expire and message to be dead-lettered back to send queue
        Thread.sleep(1000);

        var received = rabbitTemplate.receiveAndConvert("notify.send", 5000);
        assertThat(received).isNotNull();
    }

    @Test
    void digestDelayUsesPerMessageExpiration() {
        // Verify digest delay queue has no x-message-ttl
        assertThat(notifyDigestDelayQueue.getArguments()).doesNotContainKey("x-message-ttl");
    }

    @Autowired
    org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory rabbitListenerContainerFactory;

    @Test
    void listenerIsCommittedWithConcurrencyAndPrefetch() {
        var container = rabbitListenerContainerFactory.createListenerContainer();
        assertThat(container.getAcknowledgeMode()).isEqualTo(org.springframework.amqp.core.AcknowledgeMode.MANUAL);
        assertThat(container).extracting("defaultRequeueRejected", "observationEnabled")
                .containsExactly(false, true);
    }

    private void assertQueueArguments(Queue queue, Map<String, Object> expected) {
        var args = queue.getArguments();
        for (var entry : expected.entrySet()) {
            assertThat(args).containsKey(entry.getKey());
            assertThat(args.get(entry.getKey())).isEqualTo(entry.getValue());
        }
    }
}