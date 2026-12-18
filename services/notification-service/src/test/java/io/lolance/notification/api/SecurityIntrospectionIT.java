package io.lolance.notification.api;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import io.lolance.notification.support.AbstractIT;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext
class SecurityIntrospectionIT extends AbstractIT {

    static WireMockServer exchangeMock = new WireMockServer(0);

    static {
        exchangeMock.start();
    }

    @DynamicPropertySource
    static void introspectProps(DynamicPropertyRegistry registry) {
        registry.add("lolance.security.api-key.mode", () -> "introspect");
        registry.add("lolance.security.api-key.exchange-url", () -> "http://localhost:" + exchangeMock.port());
    }

    @Autowired
    MockMvc mockMvc;

    @BeforeEach
    void resetMock() {
        exchangeMock.resetAll();
    }

    @Test
    void validApiKeyAllowsAccessAndCaches() throws Exception {
        UUID playerId = UUID.randomUUID();
        exchangeMock.stubFor(WireMock.get("/api/me")
                .withHeader("X-API-Key", WireMock.equalTo("valid-key-1"))
                .willReturn(WireMock.okJson("""
                        {"playerId":"%s","displayName":"Alice","kind":"HUMAN"}
                        """.formatted(playerId))));

        mockMvc.perform(get("/api/subscriptions").header("X-API-Key", "valid-key-1"))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/subscriptions").header("X-API-Key", "valid-key-1"))
                .andExpect(status().isOk());

        exchangeMock.verify(1, WireMock.getRequestedFor(WireMock.urlEqualTo("/api/me")));
    }

    @Test
    void playerCallingAdminEndpointReturns403ProblemJson() throws Exception {
        UUID playerId = UUID.randomUUID();
        exchangeMock.stubFor(WireMock.get("/api/me")
                .withHeader("X-API-Key", WireMock.equalTo("player-key-403"))
                .willReturn(WireMock.okJson("""
                        {"playerId":"%s","displayName":"Bob","kind":"HUMAN"}
                        """.formatted(playerId))));

        mockMvc.perform(get("/admin/dlq").header("X-API-Key", "player-key-403"))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("FORBIDDEN"))
                .andExpect(jsonPath("$.traceId").exists());
    }

    @Test
    void exchangeOutageReturns503WithoutPoisoningCache() throws Exception {
        UUID playerId = UUID.randomUUID();
        exchangeMock.stubFor(WireMock.get("/api/me")
                .withHeader("X-API-Key", WireMock.equalTo("outage-key"))
                .willReturn(WireMock.serverError()));

        mockMvc.perform(get("/api/subscriptions").header("X-API-Key", "outage-key"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE"));

        // Exchange recovers -> next call immediately succeeds
        exchangeMock.stubFor(WireMock.get("/api/me")
                .withHeader("X-API-Key", WireMock.equalTo("outage-key"))
                .willReturn(WireMock.okJson("""
                        {"playerId":"%s","displayName":"Recovered","kind":"HUMAN"}
                        """.formatted(playerId))));

        mockMvc.perform(get("/api/subscriptions").header("X-API-Key", "outage-key"))
                .andExpect(status().isOk());
    }
}
