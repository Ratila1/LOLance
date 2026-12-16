package io.lolance.marketmaker.http;

/**
 * A failure below HTTP semantics: the call never produced a usable response.
 *
 * <p>{@code retryable} is the whole decision the callers need: connect failures, timeouts and
 * unreadable bodies may be retried, a response over the size limit or an interrupted call may not.</p>
 */
public final class TransportException extends RuntimeException {

    private final String code;
    private final boolean retryable;

    public TransportException(String code, String message, boolean retryable, Throwable cause) {
        super(message, cause);
        this.code = code;
        this.retryable = retryable;
    }

    public String code() {
        return code;
    }

    public boolean retryable() {
        return retryable;
    }
}
