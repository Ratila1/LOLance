package io.lolance.exchange.infrastructure.tracing;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class TracingConfigTest {

    @Test
    void resolveTracesEndpointKeepsFullSignalPath() {
        assertThat(TracingConfig.resolveTracesEndpoint("http://otel-collector:4318/v1/traces"))
                .isEqualTo("http://otel-collector:4318/v1/traces");
        assertThat(TracingConfig.resolveTracesEndpoint("http://otel-collector:4318/v1/traces/"))
                .isEqualTo("http://otel-collector:4318/v1/traces");
        assertThat(TracingConfig.resolveTracesEndpoint("http://otel-collector:4318/custom/otlp"))
                .isEqualTo("http://otel-collector:4318/custom/otlp");
    }

    @Test
    void resolveTracesEndpointAppendsSignalPathToBaseUrl() {
        assertThat(TracingConfig.resolveTracesEndpoint("http://otel-collector:4318"))
                .isEqualTo("http://otel-collector:4318/v1/traces");
        assertThat(TracingConfig.resolveTracesEndpoint("http://otel-collector:4318/"))
                .isEqualTo("http://otel-collector:4318/v1/traces");
        assertThat(TracingConfig.resolveTracesEndpoint("   "))
                .isEqualTo("http://localhost:4318/v1/traces");
    }
}
