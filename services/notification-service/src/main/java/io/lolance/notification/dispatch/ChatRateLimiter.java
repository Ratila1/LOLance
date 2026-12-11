package io.lolance.notification.dispatch;

public interface ChatRateLimiter {
    void acquire(long chatId);
}