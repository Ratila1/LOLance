package io.lolance.security;

/**
 * Thrown when the upstream introspection endpoint (exchange-service) is unreachable or returns 5xx.
 */
public class AuthBackendUnavailableException extends RuntimeException {
    public AuthBackendUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
