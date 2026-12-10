package io.lolance.hypenews.service;

public class InvalidNewsQueryException extends IllegalArgumentException {
    public InvalidNewsQueryException(String message) {
        super(message);
    }

    public InvalidNewsQueryException(String message, Throwable cause) {
        super(message, cause);
    }
}
