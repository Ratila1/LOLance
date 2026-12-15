package com.lolance.memeservice.exception;

public class MemeStorageException extends RuntimeException {

    public MemeStorageException(String message, Throwable cause) {
        super(message, cause);
    }

    public MemeStorageException(String message) {
        super(message);
    }
}
