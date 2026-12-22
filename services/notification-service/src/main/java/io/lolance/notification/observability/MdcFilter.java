package io.lolance.notification.observability;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.MDC;

import java.io.IOException;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MdcFilter implements Filter {

    private static final String TRACE_ID_HEADER = "traceparent";
    private static final String TRACE_ID_KEY = "trace_id";
    private static final String SPAN_ID_KEY = "span_id";
    private static final Pattern W3C_TRACEPARENT = Pattern.compile(
            "^[0-9a-f]{2}-([0-9a-f]{32})-([0-9a-f]{16})-[0-9a-f]{2}$");
    private static final String ZERO_TRACE_ID = "00000000000000000000000000000000";
    private static final String ZERO_SPAN_ID = "0000000000000000";

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {

        HttpServletRequest httpRequest = (HttpServletRequest) request;

        String traceId = MDC.get("traceId");
        String spanId = MDC.get("spanId");

        if (traceId == null || traceId.isBlank() || spanId == null || spanId.isBlank()) {
            String[] parsed = parseTraceParent(httpRequest.getHeader(TRACE_ID_HEADER));
            if (parsed != null) {
                traceId = parsed[0];
                spanId = parsed[1];
            }
        }

        if (traceId == null || traceId.isBlank()) {
            traceId = UUID.randomUUID().toString().replace("-", "");
        }
        if (spanId == null || spanId.isBlank()) {
            spanId = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        }

        MDC.put(TRACE_ID_KEY, traceId);
        MDC.put(SPAN_ID_KEY, spanId);

        try {
            chain.doFilter(request, response);
        } finally {
            MDC.remove(TRACE_ID_KEY);
            MDC.remove(SPAN_ID_KEY);
        }
    }

    public static void syncTraceMdc(String traceparent) {
        String traceId = MDC.get("traceId");
        String spanId = MDC.get("spanId");
        if (traceId == null || traceId.isBlank() || spanId == null || spanId.isBlank()) {
            String[] parsed = parseTraceParent(traceparent);
            if (parsed != null) {
                traceId = parsed[0];
                spanId = parsed[1];
            }
        }
        if (traceId != null && !traceId.isBlank()) {
            MDC.put(TRACE_ID_KEY, traceId);
        }
        if (spanId != null && !spanId.isBlank()) {
            MDC.put(SPAN_ID_KEY, spanId);
        }
    }

    public static void clearTraceMdc() {
        MDC.remove(TRACE_ID_KEY);
        MDC.remove(SPAN_ID_KEY);
    }

    private static String[] parseTraceParent(String header) {
        if (header == null || header.isBlank()) {
            return null;
        }
        Matcher matcher = W3C_TRACEPARENT.matcher(header.trim());
        if (!matcher.matches()) {
            return null;
        }
        String traceId = matcher.group(1);
        String spanId = matcher.group(2);
        if (ZERO_TRACE_ID.equals(traceId) || ZERO_SPAN_ID.equals(spanId)) {
            return null;
        }
        return new String[]{traceId, spanId};
    }
}
