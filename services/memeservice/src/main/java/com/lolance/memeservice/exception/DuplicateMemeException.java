package com.lolance.memeservice.exception;

public class DuplicateMemeException extends RuntimeException {

    public DuplicateMemeException(String message) {
        super(message);
    }
}
