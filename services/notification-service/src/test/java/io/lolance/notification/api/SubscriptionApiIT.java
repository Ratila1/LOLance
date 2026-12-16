package io.lolance.notification.api;

import io.lolance.notification.api.dto.CreateSubscriptionRequest;
import io.lolance.notification.api.dto.SubscriptionResponse;
import io.lolance.notification.api.dto.TelegramLinkResponse;
import io.lolance.notification.security.PlayerPrincipal;
import io.lolance.notification.support.AbstractIT;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.reactive.AutoConfigureWebTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.reactive.server.SecurityMockServerConfigurers;
import org.springframework.test.web.reactive.server.WebTestClient;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@AutoConfigureWebTestClient
class SubscriptionApiIT extends AbstractIT {

    @Autowired
    WebTestClient webTestClient;

    @Test
    void createReturns201WithSubscription() {
        var playerId = UUID.randomUUID();
        var principal = new PlayerPrincipal(playerId, "TestPlayer", "HUMAN");

        var request = new CreateSubscriptionRequest("PRICE_ABOVE", "STONKS", 15000L, false);

        var response = webTestClient.mutateWith(SecurityMockServerConfigurers.mockAuthentication(
                        org.springframework.security.authentication.TestingAuthenticationToken.unauthenticated(principal)))
                .post()
                .uri("/api/subscriptions")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(request)
                .exchange()
                .expectStatus().isCreated()
                .expectBody(SubscriptionResponse.class)
                .returnResult()
                .getResponseBody();

        assertThat(response).isNotNull();
        assertThat(response.id()).isNotNull();
        assertThat(response.type()).isEqualTo("PRICE_ABOVE");
        assertThat(response.ticker()).isEqualTo("STONKS");
        assertThat(response.thresholdMinor()).isEqualTo(15000L);
        assertThat(response.oneShot()).isFalse();
        assertThat(response.active()).isTrue();
    }

    @Test
    void getAllReturnsSubscriptions() {
        var playerId = UUID.randomUUID();
        var principal = new PlayerPrincipal(playerId, "TestPlayer", "HUMAN");

        // Create a subscription first
        var request = new CreateSubscriptionRequest("NEWS", null, null, false);
        webTestClient.mutateWith(SecurityMockServerConfigurers.mockAuthentication(
                        org.springframework.security.authentication.TestingAuthenticationToken.unauthenticated(principal)))
                .post()
                .uri("/api/subscriptions")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(request)
                .exchange()
                .expectStatus().isCreated();

        // Get all
        var response = webTestClient.mutateWith(SecurityMockServerConfigurers.mockAuthentication(
                        org.springframework.security.authentication.TestingAuthenticationToken.unauthenticated(principal)))
                .get()
                .uri("/api/subscriptions")
                .exchange()
                .expectStatus().isOk()
                .expectBodyList(SubscriptionResponse.class)
                .returnResult()
                .getResponseBody();

        assertThat(response).hasSize(1);
        assertThat(response.get(0).type()).isEqualTo("NEWS");
    }

    @Test
    void deleteRemovesSubscription() {
        var playerId = UUID.randomUUID();
        var principal = new PlayerPrincipal(playerId, "TestPlayer", "HUMAN");

        // Create
        var createResponse = webTestClient.mutateWith(SecurityMockServerConfigurers.mockAuthentication(
                        org.springframework.security.authentication.TestingAuthenticationToken.unauthenticated(principal)))
                .post()
                .uri("/api/subscriptions")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new CreateSubscriptionRequest("PRICE_ABOVE", "STONKS", 15000L, false))
                .exchange()
                .expectStatus().isCreated()
                .expectBody(SubscriptionResponse.class)
                .returnResult()
                .getResponseBody();

        // Delete
        webTestClient.mutateWith(SecurityMockServerConfigurers.mockAuthentication(
                        org.springframework.security.authentication.TestingAuthenticationToken.unauthenticated(principal)))
                .delete()
                .uri("/api/subscriptions/{id}", createResponse.id())
                .exchange()
                .expectStatus().isNoContent();

        // Verify deleted
        webTestClient.mutateWith(SecurityMockServerConfigurers.mockAuthentication(
                        org.springframework.security.authentication.TestingAuthenticationToken.unauthenticated(principal)))
                .get()
                .uri("/api/subscriptions")
                .exchange()
                .expectStatus().isOk()
                .expectBodyList(SubscriptionResponse.class)
                .hasSize(0);
    }
}

@SpringBootTest
@AutoConfigureWebTestClient
class TelegramApiIT extends AbstractIT {

    @Autowired
    WebTestClient webTestClient;

    @Test
    void getLinkReturnsCodeForNewPlayer() {
        var playerId = UUID.randomUUID();
        var principal = new PlayerPrincipal(playerId, "TestPlayer", "HUMAN");

        var response = webTestClient.mutateWith(SecurityMockServerConfigurers.mockAuthentication(
                        org.springframework.security.authentication.TestingAuthenticationToken.unauthenticated(principal)))
                .get()
                .uri("/api/telegram/link")
                .exchange()
                .expectStatus().isOk()
                .expectBody(TelegramLinkResponse.class)
                .returnResult()
                .getResponseBody();

        assertThat(response).isNotNull();
        assertThat(response.code()).isNotNull();
        assertThat(response.code()).hasSize(8);
        assertThat(response.expiresAt()).isNotNull();
    }

    @Test
    void generateLinkCreatesNewCode() {
        var playerId = UUID.randomUUID();
        var principal = new PlayerPrincipal(playerId, "TestPlayer", "HUMAN");

        var response = webTestClient.mutateWith(SecurityMockServerConfigurers.mockAuthentication(
                        org.springframework.security.authentication.TestingAuthenticationToken.unauthenticated(principal)))
                .post()
                .uri("/api/telegram/link")
                .exchange()
                .expectStatus().isOk()
                .expectBody(TelegramLinkResponse.class)
                .returnResult()
                .getResponseBody();

        assertThat(response).isNotNull();
        assertThat(response.code()).isNotNull();
        assertThat(response.code()).hasSize(8);
    }
}