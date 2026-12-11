package io.lolance.notification.domain;

public enum SentNotificationStatus {
    PENDING,
    SENDING,
    SENT,
    RETRY_SCHEDULED,
    FAILED_PERMANENT
}