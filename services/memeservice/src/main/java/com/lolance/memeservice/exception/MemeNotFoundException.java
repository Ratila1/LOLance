package com.lolance.memeservice.exception;

import java.util.UUID;

public class MemeNotFoundException extends RuntimeException {

    public MemeNotFoundException(UUID id) {
        super("Meme not found with id: " + id);
    }

    public MemeNotFoundException(String ticker) {
        super("Meme not found with ticker: " + ticker);
    }
}
