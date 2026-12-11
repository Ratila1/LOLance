package io.lolance.notification.api;

import io.lolance.notification.support.AbstractIT;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.reactive.AutoConfigureWebTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.reactive.server.WebTestClient;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@AutoConfigureWebTestClient
class AdminApiIT extends AbstractIT {

    @Autowired
    WebTestClient webTestClient;

    @Autowired
    org.jooq.DSLContext dsl;

    @Test
    void adminDlqListRequiresAdminRole() {
        webTestClient.get()
                .uri("/admin/dlq")
                .exchange()
                .expectStatus().isUnauthorized();
    }

    @Test
    void adminDlqReplayRequiresAdminRole() {
        webTestClient.post()
                .uri("/admin/dlq/some-id/replay")
                .exchange()
                .expectStatus().isUnauthorized();
    }

    @Test
    void adminDigestRunRequiresAdminRole() {
        webTestClient.post()
                .uri("/admin/digest/run")
                .exchange()
                .expectStatus().isUnauthorized();
    }

    @Test
    void adminReconcileRequiresInternalRole() {
        webTestClient.get()
                .uri("/admin/reconcile/digest/" + UUID.randomUUID())
                .exchange()
                .expectStatus().isUnauthorized();
    }

    // These tests would need proper admin/internal authentication
    // For now they verify the endpoints are protected
}