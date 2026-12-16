package io.lolance.marketmaker.exchange;

/**
 * Typed failures of the exchange REST API. The engine switches on the subtypes: 401 aborts the
 * cycle, 404/409 abort quoting for one ticker, 422 aborts one order, 429 backs off globally.
 *
 * <p>The exchange {@code code} field (RFC 9457 problem body) is preserved when present so logs can
 * say {@code reason=... code=UNKNOWN_TICKER} without dumping response bodies.</p>
 */
public sealed abstract class ExchangeApiException extends RuntimeException
        permits ExchangeApiException.Unauthorized,
                ExchangeApiException.NotFound,
                ExchangeApiException.Conflict,
                ExchangeApiException.Unprocessable,
                ExchangeApiException.RateLimited,
                ExchangeApiException.Unavailable {

    private final String code;

    protected ExchangeApiException(String code, String message) {
        super(message);
        this.code = code;
    }

    protected ExchangeApiException(String code, String message, Throwable cause) {
        super(message, cause);
        this.code = code;
    }

    public String code() {
        return code;
    }

    /** 401: the API key is missing, revoked or wrong. Never retried. */
    public static final class Unauthorized extends ExchangeApiException {
        public Unauthorized(String code, String message) {
            super(code, message);
        }
    }

    /** 404: unknown ticker / unknown order. The ticker is skipped for this cycle. */
    public static final class NotFound extends ExchangeApiException {
        public NotFound(String code, String message) {
            super(code, message);
        }
    }

    /**
     * 409: {@code INSTRUMENT_DELISTED} on placement, {@code ORDER_NOT_CANCELLABLE} on cancel.
     * The exchange does not reject self-crossing orders (it skips the player's own resting orders)
     * and a 409 never means "self-trade". The ticker is skipped for this cycle.
     */
    public static final class Conflict extends ExchangeApiException {
        public Conflict(String code, String message) {
            super(code, message);
        }
    }

    /** 422: rejected business request (insufficient funds/shares, idempotency key reuse). */
    public static final class Unprocessable extends ExchangeApiException {
        public Unprocessable(String code, String message) {
            super(code, message);
        }
    }

    /**
     * 429 or an active client-side backoff window. Carries the capped {@code Retry-After} so callers
     * can log it, but callers never retry inline: the whole client is gated until the window ends.
     */
    public static final class RateLimited extends ExchangeApiException {
        private final long retryAfterSeconds;

        public RateLimited(String code, long retryAfterSeconds, String message) {
            super(code, message);
            this.retryAfterSeconds = retryAfterSeconds;
        }

        public long retryAfterSeconds() {
            return retryAfterSeconds;
        }
    }

    /**
     * Transport failure (timeout, connection reset) or unexpected status (5xx, unparsable body).
     * Only transport failures are {@link #retryable()}: they are retried once with the same request
     * (and therefore the same Idempotency-Key for order placement).
     */
    public static final class Unavailable extends ExchangeApiException {
        private final boolean retryable;

        private Unavailable(String code, String message, Throwable cause, boolean retryable) {
            super(code, message, cause);
            this.retryable = retryable;
        }

        public static Unavailable transport(String code, String message, Throwable cause) {
            return new Unavailable(code, message, cause, true);
        }

        public static Unavailable protocol(String code, String message) {
            return new Unavailable(code, message, null, false);
        }

        /** 502/503/504: the exchange is temporarily unable to answer; worth retrying. */
        public static Unavailable serverError(String code, String message) {
            return new Unavailable(code, message, null, true);
        }

        public boolean retryable() {
            return retryable;
        }
    }
}
