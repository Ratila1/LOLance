package io.lolance.exchange.infrastructure.messaging;

/**
 * Permanent (non-retryable) meme-event failure: goes straight to DLT via
 * {@link KafkaConsumerConfig} error handler, never acked as success.
 */
public class PermanentMemeEventException extends RuntimeException {
    public PermanentMemeEventException(String message) {
        super(message);
    }

    public PermanentMemeEventException(String message, Throwable cause) {
        super(message, cause);
    }
}
