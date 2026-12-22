package com.lolance.memeservice.security;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

class IntrospectApiKeyVerifierTest {

    private static WireMockServer wireMock;

    private IntrospectApiKeyVerifier verifier;

    @BeforeAll
    static void startWireMock() {
        wireMock = new WireMockServer(WireMockConfiguration.options().dynamicPort());
        wireMock.start();
    }

    @AfterAll
    static void stopWireMock() {
        wireMock.stop();
    }

    @BeforeEach
    void setUp() {
        wireMock.resetAll();
        RestClient client = RestClient.builder().baseUrl(wireMock.baseUrl()).build();
        verifier = new IntrospectApiKeyVerifier(client, Duration.ofSeconds(60));
    }

    @Test
    void verify_returnsPrincipalAndCachesPositiveResult() {
        UUID playerId = UUID.randomUUID();
        wireMock.stubFor(WireMock.get(urlPathEqualTo("/api/me"))
            .withHeader("X-API-Key", equalTo("lol_dev_valid"))
            .willReturn(aResponse()
                .withStatus(200)
                .withHeader("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                .withBody("""
                    {
                      "playerId": "%s",
                      "displayName": "TraderJoe",
                      "kind": "PLAYER"
                    }
                    """.formatted(playerId))));

        Optional<PlayerPrincipal> first = verifier.verify("lol_dev_valid");
        Optional<PlayerPrincipal> second = verifier.verify("lol_dev_valid");

        assertThat(first).isPresent();
        assertThat(first.get().playerId()).isEqualTo(playerId);
        assertThat(first.get().kind()).isEqualTo("PLAYER");
        assertThat(second).isEqualTo(first);
        wireMock.verify(1, getRequestedFor(urlPathEqualTo("/api/me")));
    }

    @Test
    void verify_returnsEmptyAndCachesNegativeResultOn401() {
        wireMock.stubFor(WireMock.get(urlPathEqualTo("/api/me"))
            .withHeader("X-API-Key", equalTo("lol_dev_invalid"))
            .willReturn(aResponse().withStatus(401)));

        assertThat(verifier.verify("lol_dev_invalid")).isEmpty();
        assertThat(verifier.verify("lol_dev_invalid")).isEmpty();
        wireMock.verify(1, getRequestedFor(urlPathEqualTo("/api/me")));
    }

    @Test
    void verify_doesNotCacheTransient503Failure() {
        wireMock.stubFor(WireMock.get(urlPathEqualTo("/api/me"))
            .withHeader("X-API-Key", equalTo("lol_dev_temp_fail"))
            .willReturn(aResponse().withStatus(503)));

        assertThat(verifier.verify("lol_dev_temp_fail")).isEmpty();
        assertThat(verifier.verify("lol_dev_temp_fail")).isEmpty();
        wireMock.verify(2, getRequestedFor(urlPathEqualTo("/api/me")));
    }

    @Test
    void verify_returnsEmptyForBlankKeyWithoutHttpCall() {
        assertThat(verifier.verify("   ")).isEmpty();
        wireMock.verify(0, getRequestedFor(urlPathEqualTo("/api/me")));
    }
}
