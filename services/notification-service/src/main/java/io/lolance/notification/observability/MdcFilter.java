package io.lolance.notification.observability;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.UUID;

@Component
public class MdcFilter implements Filter {

    private static final String TRACE_ID_HEADER = "traceparent";
    private static final String TRACE_ID_KEY = "trace_id";
    private static final String SPAN_ID_KEY = "span_id";

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        
        HttpServletRequest httpRequest = (HttpServletRequest) request;
        
        String traceParent = httpRequest.getHeader(TRACE_ID_HEADER);
        String traceId = null;
        String spanId = null;

        if (traceParent != null && !traceParent.isBlank()) {
            // Parse W3C traceparent: version-trace-id-span-id-flags
            String[] parts = traceParent.split("-");
            if (parts.length >= 3) {
                traceId = parts[1];
                spanId = parts[2];
            }
        }

        if (traceId == null) {
            traceId = UUID.randomUUID().toString().replace("-", "");
        }
        if (spanId == null) {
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
}