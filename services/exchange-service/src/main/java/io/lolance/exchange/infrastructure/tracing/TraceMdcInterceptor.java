package io.lolance.exchange.infrastructure.tracing;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.TraceContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import java.util.HashMap;
import java.util.Map;

/**
 * Puts the current trace/span ids into MDC so ECS logs carry {@code trace.id}/{@code span.id},
 * and restores the previous values after the request so they cannot leak into another thread.
 */
@Component
public class TraceMdcInterceptor implements HandlerInterceptor {

    private static final String TRACE_ID = "traceId";
    private static final String SPAN_ID = "spanId";

    private final Tracer tracer;
    private final ThreadLocal<Map<String, String>> previous = ThreadLocal.withInitial(HashMap::new);

    public TraceMdcInterceptor(Tracer tracer) {
        this.tracer = tracer;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        Map<String, String> prior = new HashMap<>();
        String priorTraceId = MDC.get(TRACE_ID);
        String priorSpanId = MDC.get(SPAN_ID);
        if (priorTraceId != null) {
            prior.put(TRACE_ID, priorTraceId);
        }
        if (priorSpanId != null) {
            prior.put(SPAN_ID, priorSpanId);
        }
        previous.set(prior);

        Span span = tracer.currentSpan();
        if (span != null && hasContext(span)) {
            TraceContext context = span.context();
            MDC.put(TRACE_ID, context.traceId());
            MDC.put(SPAN_ID, context.spanId());
        }
        return true;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler, Exception ex) {
        Map<String, String> prior = previous.get();
        if (prior != null) {
            restore(TRACE_ID, prior.get(TRACE_ID));
            restore(SPAN_ID, prior.get(SPAN_ID));
            previous.remove();
        }
    }

    private static boolean hasContext(Span span) {
        TraceContext context = span.context();
        String traceId = context.traceId();
        String spanId = context.spanId();
        return traceId != null && spanId != null && !traceId.isBlank() && !spanId.isBlank()
                && !isZero(traceId) && !isZero(spanId);
    }

    private static void restore(String key, String value) {
        if (value == null) {
            MDC.remove(key);
        } else {
            MDC.put(key, value);
        }
    }

    private static boolean isZero(String hex) {
        for (int i = 0; i < hex.length(); i++) {
            if (hex.charAt(i) != '0') {
                return false;
            }
        }
        return true;
    }
}