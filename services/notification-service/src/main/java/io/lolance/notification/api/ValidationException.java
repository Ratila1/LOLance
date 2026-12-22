package io.lolance.notification.api;

public class ValidationException extends RuntimeException {
    public ValidationException(String message) {
        super(message);
    }
}
