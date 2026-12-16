package io.lolance.notification.dispatch;

import io.lolance.notification.domain.SendNotification;

public interface NotificationSender {
    SendOutcome send(SendNotification notification);

    sealed interface SendOutcome permits SendOutcome.Delivered, SendOutcome.RateLimited, SendOutcome.TemporaryFailure, SendOutcome.PermanentlyFailed {
        record Delivered(long messageId) implements SendOutcome {}
        record RateLimited(int retryAfterSeconds) implements SendOutcome {}
        record TemporaryFailure(Throwable cause) implements SendOutcome {}
        record PermanentlyFailed(ChatGoneReason reason) implements SendOutcome {}

        enum ChatGoneReason {
            FORBIDDEN,
            CHAT_NOT_FOUND,
            USER_DEACTIVATED
        }
    }
}