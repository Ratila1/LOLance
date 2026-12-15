package io.lolance.exchange.infrastructure.tracing;

import io.micrometer.tracing.BaggageManager;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.handler.DefaultTracingObservationHandler;
import io.micrometer.tracing.otel.bridge.OtelCurrentTraceContext;
import io.micrometer.tracing.otel.bridge.OtelTracer;
import io.micrometer.observation.ObservationRegistry;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.exporter.otlp.http.trace.OtlpHttpSpanExporter;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.resources.Resource;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.export.BatchSpanProcessor;
import io.opentelemetry.sdk.trace.samplers.Sampler;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.micrometer.observation.autoconfigure.ObservationRegistryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Explicit Micrometer Tracing bridge wiring. The OTLP/OTel bridge jars on the
 * classpath do not ship an auto-configuration import, so the SDK provider and
 * the {@link Tracer} bean are created here instead.
 */
@Configuration
public class TracingConfig {

    @Bean(destroyMethod = "close")
    public SdkTracerProvider tracerProvider(
            @Value("${management.otlp.tracing.endpoint:http://localhost:4318/v1/traces}") String endpoint,
            @Value("${management.tracing.sampling.probability:1.0}") double samplingProbability) {
        String baseEndpoint = endpoint.endsWith("/v1/traces")
                ? endpoint.substring(0, endpoint.length() - "/v1/traces".length())
                : endpoint;
        OtlpHttpSpanExporter exporter = OtlpHttpSpanExporter.builder()
                .setEndpoint(baseEndpoint)
                .build();
        return SdkTracerProvider.builder()
                .addSpanProcessor(BatchSpanProcessor.builder(exporter).build())
                .setSampler(Sampler.parentBased(Sampler.traceIdRatioBased(samplingProbability)))
                .setResource(Resource.getDefault())
                .build();
    }

    @Bean
    @ConditionalOnMissingBean
    public Tracer tracer(SdkTracerProvider tracerProvider) {
        OpenTelemetry openTelemetry = OpenTelemetrySdk.builder()
                .setTracerProvider(tracerProvider)
                .build();
        io.opentelemetry.api.trace.Tracer otelTracer = openTelemetry.getTracer("exchange-service");
        return new OtelTracer(
                otelTracer,
                new OtelCurrentTraceContext(),
                event -> { },
                BaggageManager.NOOP);
    }

    @Bean
    public ObservationRegistryCustomizer<ObservationRegistry> tracingObservationRegistryCustomizer(Tracer tracer) {
        return registry -> registry.observationConfig()
                .observationHandler(new DefaultTracingObservationHandler(tracer));
    }
}