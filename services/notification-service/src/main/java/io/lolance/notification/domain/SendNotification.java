package io.lolance.notification.domain;

import java.time.Instant;
import java.util.UUID;

public record SendNotification(
        String notificationId,
        UUID subscriptionId,
        UUID playerId,
        long chatId,
        NotificationKind kind,
        String text,
        String digestDay,
        Instant createdAt,
        int attempt
) {
    public SendNotification(
            String notificationId,
            UUID subscriptionId,
            UUID playerId,
            long chatId,
            NotificationKind kind,
            String text,
            Instant createdAt,
            int attempt
    ) {
        this(notificationId, subscriptionId, playerId, chatId, kind, text, null, createdAt, attempt);
    }
}