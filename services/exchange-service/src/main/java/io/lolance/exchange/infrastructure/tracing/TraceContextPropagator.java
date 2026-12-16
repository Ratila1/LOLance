package io.lolance.exchange.infrastructure.tracing;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.TraceContext;
import org.springframework.stereotype.Component;

/**
 * Builds a W3C {@code traceparent} header value from the current server span so the
 * same trace can be continued by Kafka consumers (outbox event {@code trace_context}).
 */
@Component
public class TraceContextPropagator {

    private final Tracer tracer;

    public TraceContextPropagator(Tracer tracer) {
        this.tracer = tracer;
    }

    public String currentTraceparent() {
        Span span = tracer.currentSpan();
        if (span == null) {
            return null;
        }
        TraceContext context = span.context();
        String traceId = context.traceId();
        String spanId = context.spanId();
        if (traceId == null || spanId == null || traceId.isBlank() || spanId.isBlank()) {
            return null;
        }
        if (isZero(traceId) || isZero(spanId)) {
            return null;
        }
        String flags = context.sampled() ? "01" : "00";
        return "00-" + traceId + "-" + spanId + "-" + flags;
    }

    private static boolean isZero(String hex) {
        for (int i = 0; i < hex.length(); i++) {
            char c = hex.charAt(i);
            if (c != '0') {
                return false;
            }
        }
        return true;
    }
}