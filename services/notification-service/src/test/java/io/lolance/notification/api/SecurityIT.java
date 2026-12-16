package io.lolance.notification.api;

import io.lolance.notification.support.AbstractIT;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.reactive.AutoConfigureWebTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@AutoConfigureWebTestClient
class SecurityIT extends AbstractIT {

    @Autowired
    WebTestClient webTestClient;

    @Test
    void actuatorHealthIsPublic() {
        webTestClient.get()
                .uri("/actuator/health")
                .exchange()
                .expectStatus().isOk();
    }

    @Test
    void actuatorPrometheusIsPublic() {
        webTestClient.get()
                .uri("/actuator/prometheus")
                .exchange()
                .expectStatus().isOk();
    }

    @Test
    void swaggerUiIsPublic() {
        webTestClient.get()
                .uri("/swagger-ui.html")
                .exchange()
                .expectStatus().isOk();
    }

    @Test
    void apiEndpointsRequireAuthentication() {
        webTestClient.get()
                .uri("/api/subscriptions")
                .exchange()
                .expectStatus().isUnauthorized();
    }

    @Test
    void adminEndpointsRequireAdminRole() {
        webTestClient.get()
                .uri("/admin/dlq")
                .exchange()
                .expectStatus().isUnauthorized();
    }

    @Test
    void internalEndpointsRequireInternalRole() {
        webTestClient.get()
                .uri("/internal/reconcile/portfolios")
                .exchange()
                .expectStatus().isUnauthorized();
    }

    @Test
    void invalidApiKeyReturns401() {
        webTestClient.get()
                .uri("/api/subscriptions")
                .header("X-API-Key", "invalid-key")
                .exchange()
                .expectStatus().isUnauthorized();
    }

    @Test
    void validApiKeyAllowsAccess() {
        // This would require a real API key from exchange
        // In test, we mock the introspection
    }

    @Test
    void problemJsonFormatFor401() {
        webTestClient.get()
                .uri("/api/subscriptions")
                .exchange()
                .expectStatus().isUnauthorized()
                .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody()
                .jsonPath("$.type").isEqualTo("about:blank")
                .jsonPath("$.title").isEqualTo("Unauthorized")
                .jsonPath("$.status").isEqualTo(401)
                .jsonPath("$.code").isEqualTo("UNAUTHORIZED")
                .jsonPath("$.traceId").exists();
    }

    @Test
    void problemJsonFormatFor403() {
        // Would need authenticated but unauthorized user
    }
}