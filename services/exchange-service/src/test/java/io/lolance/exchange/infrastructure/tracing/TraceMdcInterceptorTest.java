package io.lolance.exchange.infrastructure.tracing;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.TraceContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.slf4j.MDC;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TraceMdcInterceptorTest {

    @AfterEach
    void clearMdc() {
        MDC.clear();
    }

    @Test
    void bindsAndRestoresMdc() {
        Tracer tracer = mock(Tracer.class);
        Span span = mock(Span.class);
        TraceContext context = mock(TraceContext.class);
        when(tracer.currentSpan()).thenReturn(span);
        when(span.context()).thenReturn(context);
        when(context.traceId()).thenReturn("a".repeat(32));
        when(context.spanId()).thenReturn("b".repeat(16));
        when(context.sampled()).thenReturn(true);

        TraceMdcInterceptor interceptor = new TraceMdcInterceptor(tracer);
        MDC.put("traceId", "old-trace");
        MDC.put("spanId", "old-span");

        var request = new MockHttpServletRequest();
        var response = new MockHttpServletResponse();
        assertThat(interceptor.preHandle(request, response, new Object())).isTrue();
        assertThat(MDC.get("traceId")).isEqualTo("a".repeat(32));
        assertThat(MDC.get("spanId")).isEqualTo("b".repeat(16));

        interceptor.afterCompletion(request, response, new Object(), null);
        assertThat(MDC.get("traceId")).isEqualTo("old-trace");
        assertThat(MDC.get("spanId")).isEqualTo("old-span");
    }

    @Test
    void clearsMdcWhenNoPreviousValue() {
        Tracer tracer = mock(Tracer.class);
        Span span = mock(Span.class);
        TraceContext context = mock(TraceContext.class);
        when(tracer.currentSpan()).thenReturn(span);
        when(span.context()).thenReturn(context);
        when(context.traceId()).thenReturn("c".repeat(32));
        when(context.spanId()).thenReturn("d".repeat(16));
        when(context.sampled()).thenReturn(false);

        TraceMdcInterceptor interceptor = new TraceMdcInterceptor(tracer);
        var request = new MockHttpServletRequest();
        var response = new MockHttpServletResponse();
        interceptor.preHandle(request, response, new Object());
        assertThat(MDC.get("traceId")).isEqualTo("c".repeat(32));

        interceptor.afterCompletion(request, response, new Object(), null);
        assertThat(MDC.get("traceId")).isNull();
        assertThat(MDC.get("spanId")).isNull();
    }

    @Test
    void leavesMdcUntouchedWithoutSpan() {
        Tracer tracer = mock(Tracer.class);
        when(tracer.currentSpan()).thenReturn(null);
        MDC.put("traceId", "keep-me");

        TraceMdcInterceptor interceptor = new TraceMdcInterceptor(tracer);
        var request = new MockHttpServletRequest();
        var response = new MockHttpServletResponse();
        interceptor.preHandle(request, response, new Object());
        interceptor.afterCompletion(request, response, new Object(), null);

        assertThat(MDC.get("traceId")).isEqualTo("keep-me");
    }

    @Test
    void doesNotBindZeroTraceContext() {
        Tracer tracer = mock(Tracer.class);
        Span span = mock(Span.class);
        TraceContext context = mock(TraceContext.class);
        when(tracer.currentSpan()).thenReturn(span);
        when(span.context()).thenReturn(context);
        when(context.traceId()).thenReturn("0".repeat(32));
        when(context.spanId()).thenReturn("0".repeat(16));
        when(context.sampled()).thenReturn(false);

        TraceMdcInterceptor interceptor = new TraceMdcInterceptor(tracer);
        var request = new MockHttpServletRequest();
        var response = new MockHttpServletResponse();
        interceptor.preHandle(request, response, new Object());
        assertThat(MDC.get("traceId")).isNull();
        assertThat(MDC.get("spanId")).isNull();
        interceptor.afterCompletion(request, response, new Object(), null);
    }

    @Test
    void propagatorEmitsFlagsForUnsampledSpan() {
        Tracer tracer = mock(Tracer.class);
        Span span = mock(Span.class);
        TraceContext context = mock(TraceContext.class);
        when(tracer.currentSpan()).thenReturn(span);
        when(span.context()).thenReturn(context);
        when(context.traceId()).thenReturn("a".repeat(32));
        when(context.spanId()).thenReturn("b".repeat(16));
        when(context.sampled()).thenReturn(false);

        assertThat(new TraceContextPropagator(tracer).currentTraceparent())
                .isEqualTo("00-" + "a".repeat(32) + "-" + "b".repeat(16) + "-00");
    }

    @Test
    void propagatorReturnsNullForNoopContext() {
        Tracer tracer = mock(Tracer.class);
        Span span = mock(Span.class);
        TraceContext context = mock(TraceContext.class);
        when(tracer.currentSpan()).thenReturn(span);
        when(span.context()).thenReturn(context);
        when(context.traceId()).thenReturn("0".repeat(32));
        when(context.spanId()).thenReturn("0".repeat(16));
        when(context.sampled()).thenReturn(false);

        assertThat(new TraceContextPropagator(tracer).currentTraceparent()).isNull();
    }

    @Test
    void propagatorEmitsSampledFlags() {
        Tracer tracer = mock(Tracer.class);
        Span span = mock(Span.class);
        TraceContext context = mock(TraceContext.class);
        when(tracer.currentSpan()).thenReturn(span);
        when(span.context()).thenReturn(context);
        when(context.traceId()).thenReturn("a".repeat(32));
        when(context.spanId()).thenReturn("b".repeat(16));
        when(context.sampled()).thenReturn(true);

        assertThat(new TraceContextPropagator(tracer).currentTraceparent())
                .isEqualTo("00-" + "a".repeat(32) + "-" + "b".repeat(16) + "-01");
    }
}