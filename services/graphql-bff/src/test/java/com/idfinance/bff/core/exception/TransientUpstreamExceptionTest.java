package com.idfinance.bff.core.exception;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;

class TransientUpstreamExceptionTest {

    @Test
    void timeoutFactoryBuildsTimedOutTransientException() {
        TimeoutException cause = new TimeoutException("internal-secret-host timed out");

        TransientUpstreamException ex = TransientUpstreamException.timeout("trace-timeout", cause);

        assertThat(ex).isNotInstanceOf(ExchangeApiException.class);
        assertThat(ex.getKind()).isEqualTo(TransientUpstreamException.Kind.TIMEOUT);
        assertThat(ex.getHttpStatus()).isEqualTo(504);
        assertThat(ex.getCode()).isEqualTo("UPSTREAM_TIMEOUT");
        assertThat(ex.getMessage()).isEqualTo("Upstream request timed out");
        assertThat(ex.getTraceId()).isEqualTo("trace-timeout");
        assertThat(ex.getCause()).isSameAs(cause);
        assertThat(ex.getExtensions())
                .containsEntry("type", "about:blank")
                .containsEntry("title", "Gateway Timeout")
                .containsEntry("status", 504)
                .containsEntry("detail", "Upstream request timed out")
                .containsEntry("httpStatus", 504)
                .containsEntry("code", "UPSTREAM_TIMEOUT")
                .containsEntry("traceId", "trace-timeout");
    }

    @Test
    void unavailableFactoryBuildsUnavailableTransientException() {
        IOException cause = new IOException("connection refused");

        TransientUpstreamException ex = TransientUpstreamException.unavailable(cause);

        assertThat(ex).isNotInstanceOf(ExchangeApiException.class);
        assertThat(ex.getKind()).isEqualTo(TransientUpstreamException.Kind.UNAVAILABLE);
        assertThat(ex.getHttpStatus()).isEqualTo(503);
        assertThat(ex.getCode()).isEqualTo("UPSTREAM_UNAVAILABLE");
        assertThat(ex.getMessage()).isEqualTo("Upstream service is unavailable");
        assertThat(ex.getTraceId()).isNull();
        assertThat(ex.getCause()).isSameAs(cause);
        assertThat(ex.getExtensions())
                .containsEntry("type", "about:blank")
                .containsEntry("title", "Service Unavailable")
                .containsEntry("status", 503)
                .containsEntry("detail", "Upstream service is unavailable")
                .containsEntry("httpStatus", 503)
                .containsEntry("code", "UPSTREAM_UNAVAILABLE")
                .doesNotContainKey("traceId");
    }
}
