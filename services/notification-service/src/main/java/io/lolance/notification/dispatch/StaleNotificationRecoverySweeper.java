package io.lolance.notification.dispatch;

import io.lolance.notification.domain.NotificationKind;
import io.lolance.notification.domain.SendNotification;
import io.lolance.notification.domain.SentNotificationStatus;
import io.lolance.notification.observability.LogMasker;
import io.lolance.notification.observability.NotificationMetrics;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Periodically recovers notifications stuck in {@code SENDING} (e.g. worker crash before basicAck)
 * or orphaned {@code PENDING} outbox rows whose RabbitMQ publish failed after DB commit.
 */
@Component
public class StaleNotificationRecoverySweeper {

    private static final Logger log = LoggerFactory.getLogger(StaleNotificationRecoverySweeper.class);
    private static final int MAX_ATTEMPTS = 5;

    private final SentNotificationRepository repository;
    private final NotificationPublisher publisher;
    private final DlqRouter dlqRouter;
    private final TransactionTemplate transactionTemplate;
    private final NotificationMetrics metrics;
    private final LogMasker logMasker;
    private final Duration staleThreshold;
    private final int batchSize;

    public StaleNotificationRecoverySweeper(
            SentNotificationRepository repository,
            NotificationPublisher publisher,
            DlqRouter dlqRouter,
            TransactionTemplate transactionTemplate,
            NotificationMetrics metrics,
            LogMasker logMasker,
            @Value("${notification.dispatch.stale-threshold-seconds:60}") long staleThresholdSeconds,
            @Value("${notification.dispatch.stale-recovery-batch-size:100}") int batchSize) {
        this.repository = repository;
        this.publisher = publisher;
        this.dlqRouter = dlqRouter;
        this.transactionTemplate = transactionTemplate;
        this.metrics = metrics;
        this.logMasker = logMasker;
        this.staleThreshold = Duration.ofSeconds(Math.max(1, staleThresholdSeconds));
        this.batchSize = Math.max(1, batchSize);
    }

    @Scheduled(
            fixedDelayString = "${notification.dispatch.stale-recovery-interval-ms:30000}",
            initialDelayString = "${notification.dispatch.stale-recovery-initial-delay-ms:30000}"
    )
    public int recoverStale() {
        List<RecoveryAction> actions = transactionTemplate.execute(status -> {
            Instant now = Instant.now();
            Instant staleBefore = now.minus(staleThreshold);
            var staleRows = repository.findStaleForRecovery(staleBefore, batchSize);
            if (staleRows.isEmpty()) {
                return List.of();
            }

            List<RecoveryAction> planned = new ArrayList<>(staleRows.size());
            for (var row : staleRows) {
                NotificationKind kind = NotificationKind.valueOf(row.getKind());
                int attempt = row.getAttempt() != null ? row.getAttempt() : 0;
                boolean fromSending = SentNotificationStatus.SENDING.name().equals(row.getStatus());

                if (fromSending && attempt >= MAX_ATTEMPTS) {
                    repository.markRecoveredToDlq(row.getNotificationId(), "Stale SENDING exceeded max attempts", now);
                    var msg = new SendNotification(
                            row.getNotificationId(), row.getSubscriptionId(), row.getPlayerId(),
                            row.getChatId(), kind, row.getText(), row.getDigestDay(), row.getCreatedAt(), attempt
                    );
                    planned.add(new RecoveryAction(msg, true, true));
                } else if (fromSending) {
                    int nextAttempt = attempt + 1;
                    repository.markRecoveredToRetry(row.getNotificationId(), nextAttempt, "Recovered from stale SENDING lock", now);
                    var msg = new SendNotification(
                            row.getNotificationId(), row.getSubscriptionId(), row.getPlayerId(),
                            row.getChatId(), kind, row.getText(), row.getDigestDay(), row.getCreatedAt(), nextAttempt
                    );
                    planned.add(new RecoveryAction(msg, false, true));
                } else {
                    // Orphaned PENDING outbox row
                    repository.touchPendingForRetry(row.getNotificationId(), now);
                    var msg = new SendNotification(
                            row.getNotificationId(), row.getSubscriptionId(), row.getPlayerId(),
                            row.getChatId(), kind, row.getText(), row.getDigestDay(), row.getCreatedAt(), attempt
                    );
                    planned.add(new RecoveryAction(msg, false, false));
                }
            }
            return planned;
        });

        if (actions == null || actions.isEmpty()) {
            return 0;
        }

        int published = 0;
        for (var action : actions) {
            var msg = action.notification();
            try {
                if (action.toDlq()) {
                    dlqRouter.toDlq(msg);
                    metrics.incrementSent(msg.kind().name(), "permanently_failed");
                    log.warn("Recovered stale notification {} after {} attempts -> DLQ",
                            msg.notificationId(), msg.attempt());
                } else {
                    publisher.publish(msg);
                    if (action.fromSending()) {
                        metrics.incrementRetry();
                    }
                    log.warn("Recovered stale notification {} -> notify.send (attempt={})",
                            msg.notificationId(), msg.attempt());
                }
                published++;
            } catch (Exception ex) {
                log.warn("Failed to republish stale notification {}: {}",
                        msg.notificationId(), logMasker.mask(ex.getMessage()));
            }
        }
        return published;
    }

    private record RecoveryAction(SendNotification notification, boolean toDlq, boolean fromSending) {}
}
