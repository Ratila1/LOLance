package com.idfinance.bff.core.exception;

import lombok.Getter;

import java.util.Map;

import static com.idfinance.bff.core.util.ApiExtensionBuilder.buildProblemDetails;

@Getter
public class TransientUpstreamException extends RuntimeException {

    public static final String UPSTREAM_UNAVAILABLE_CODE = "UPSTREAM_UNAVAILABLE";
    public static final String UPSTREAM_TIMEOUT_CODE = "UPSTREAM_TIMEOUT";
    public static final String UNAVAILABLE_MESSAGE = "Upstream service is unavailable";
    public static final String TIMEOUT_MESSAGE = "Upstream request timed out";
    public static final String UNAVAILABLE_TITLE = "Service Unavailable";
    public static final String TIMEOUT_TITLE = "Gateway Timeout";
    public static final int UNAVAILABLE_STATUS = 503;
    public static final int TIMEOUT_STATUS = 504;

    public enum Kind {
        UNAVAILABLE,
        TIMEOUT
    }

    private final Kind kind;
    private final int httpStatus;
    private final String code;
    private final String traceId;
    private final Map<String, Object> extensions;

    private TransientUpstreamException(
            Kind kind,
            int httpStatus,
            String title,
            String code,
            String message,
            String traceId,
            Throwable cause
    ) {
        super(message, cause);
        this.kind = kind;
        this.httpStatus = httpStatus;
        this.code = code;
        this.traceId = traceId;
        this.extensions = buildProblemDetails(null, title, httpStatus, message, null, code, traceId, null);
    }

    public static TransientUpstreamException timeout(Throwable cause) {
        return timeout(null, cause);
    }

    public static TransientUpstreamException timeout(String traceId, Throwable cause) {
        return new TransientUpstreamException(
                Kind.TIMEOUT,
                TIMEOUT_STATUS,
                TIMEOUT_TITLE,
                UPSTREAM_TIMEOUT_CODE,
                TIMEOUT_MESSAGE,
                traceId,
                cause
        );
    }

    public static TransientUpstreamException unavailable(Throwable cause) {
        return unavailable(null, cause);
    }

    public static TransientUpstreamException unavailable(String traceId, Throwable cause) {
        return new TransientUpstreamException(
                Kind.UNAVAILABLE,
                UNAVAILABLE_STATUS,
                UNAVAILABLE_TITLE,
                UPSTREAM_UNAVAILABLE_CODE,
                UNAVAILABLE_MESSAGE,
                traceId,
                cause
        );
    }
}
