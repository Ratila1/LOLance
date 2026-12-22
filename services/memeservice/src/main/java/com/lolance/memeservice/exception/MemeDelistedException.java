package com.lolance.memeservice.exception;

public class MemeDelistedException extends RuntimeException {

    public MemeDelistedException(String identifier) {
        super("Meme is delisted: " + identifier);
    }
}
