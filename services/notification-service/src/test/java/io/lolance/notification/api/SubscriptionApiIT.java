package io.lolance.notification.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.lolance.notification.api.dto.CreateSubscriptionRequest;
import io.lolance.notification.api.dto.SubscriptionResponse;
import io.lolance.notification.api.dto.TelegramLinkResponse;
import io.lolance.security.PlayerPrincipal;
import io.lolance.notification.support.AbstractIT;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class SubscriptionApiIT extends AbstractIT {

    @Autowired
    MockMvc mockMvc;

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    @Test
    void createReturns201WithSubscription() throws Exception {
        var playerId = UUID.randomUUID();
        var principal = new PlayerPrincipal(playerId, "TestPlayer", "HUMAN");

        var request = new CreateSubscriptionRequest("PRICE_ABOVE", "STONKS", 15000L, false);

        var result = mockMvc.perform(post("/api/subscriptions")
                        .with(authentication(new TestingAuthenticationToken(principal, null, "ROLE_PLAYER")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andReturn();

        var response = objectMapper.readValue(
                result.getResponse().getContentAsString(), SubscriptionResponse.class);

        assertThat(response).isNotNull();
        assertThat(response.id()).isNotNull();
        assertThat(response.type()).isEqualTo("PRICE_ABOVE");
        assertThat(response.ticker()).isEqualTo("STONKS");
        assertThat(response.thresholdMinor()).isEqualTo(15000L);
        assertThat(response.oneShot()).isFalse();
        assertThat(response.active()).isTrue();
    }

    @Test
    void getAllReturnsSubscriptions() throws Exception {
        var playerId = UUID.randomUUID();
        var principal = new PlayerPrincipal(playerId, "TestPlayer", "HUMAN");

        // Create a subscription first
        var request = new CreateSubscriptionRequest("NEWS", null, null, false);
        mockMvc.perform(post("/api/subscriptions")
                        .with(authentication(new TestingAuthenticationToken(principal, null, "ROLE_PLAYER")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated());

        // Get all
        var result = mockMvc.perform(get("/api/subscriptions")
                        .with(authentication(new TestingAuthenticationToken(principal, null, "ROLE_PLAYER"))))
                .andExpect(status().isOk())
                .andReturn();

        var response = objectMapper.readValue(
                result.getResponse().getContentAsString(), SubscriptionResponse[].class);

        assertThat(response).hasSize(1);
        assertThat(response[0].type()).isEqualTo("NEWS");
    }

    @Test
    void deleteRemovesSubscription() throws Exception {
        var playerId = UUID.randomUUID();
        var principal = new PlayerPrincipal(playerId, "TestPlayer", "HUMAN");

        // Create
        var createResult = mockMvc.perform(post("/api/subscriptions")
                        .with(authentication(new TestingAuthenticationToken(principal, null, "ROLE_PLAYER")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new CreateSubscriptionRequest("PRICE_ABOVE", "STONKS", 15000L, false))))
                .andExpect(status().isCreated())
                .andReturn();
        var createResponse = objectMapper.readValue(
                createResult.getResponse().getContentAsString(), SubscriptionResponse.class);

        // Delete
        mockMvc.perform(delete("/api/subscriptions/{id}", createResponse.id())
                        .with(authentication(new TestingAuthenticationToken(principal, null, "ROLE_PLAYER"))))
                .andExpect(status().isNoContent());

        // Verify deleted
        mockMvc.perform(get("/api/subscriptions")
                        .with(authentication(new TestingAuthenticationToken(principal, null, "ROLE_PLAYER"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isEmpty());
    }

    @Test
    void deleteOtherPlayersSubscriptionReturns404IdorProtection() throws Exception {
        var owner = new PlayerPrincipal(UUID.randomUUID(), "Owner", "HUMAN");
        var attacker = new PlayerPrincipal(UUID.randomUUID(), "Attacker", "HUMAN");

        var createResult = mockMvc.perform(post("/api/subscriptions")
                        .with(authentication(new TestingAuthenticationToken(owner, null, "ROLE_PLAYER")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new CreateSubscriptionRequest("PRICE_ABOVE", "STONKS", 15000L, false))))
                .andExpect(status().isCreated())
                .andReturn();
        var created = objectMapper.readValue(
                createResult.getResponse().getContentAsString(), SubscriptionResponse.class);

        mockMvc.perform(delete("/api/subscriptions/{id}", created.id())
                        .with(authentication(new TestingAuthenticationToken(attacker, null, "ROLE_PLAYER"))))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));

        mockMvc.perform(get("/api/subscriptions")
                        .with(authentication(new TestingAuthenticationToken(owner, null, "ROLE_PLAYER"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));
    }

    @Test
    void invalidUuidAndMalformedJsonAndUnsupportedMethodReturnProblemJsonWithCodeAndTraceId() throws Exception {
        var principal = new PlayerPrincipal(UUID.randomUUID(), "TestPlayer", "HUMAN");

        mockMvc.perform(delete("/api/subscriptions/not-a-uuid")
                        .with(authentication(new TestingAuthenticationToken(principal, null, "ROLE_PLAYER"))))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("VALIDATION"))
                .andExpect(jsonPath("$.traceId").isNotEmpty());

        mockMvc.perform(post("/api/subscriptions")
                        .with(authentication(new TestingAuthenticationToken(principal, null, "ROLE_PLAYER")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{broken-json"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("VALIDATION"))
                .andExpect(jsonPath("$.traceId").isNotEmpty());

        mockMvc.perform(patch("/api/subscriptions")
                        .with(authentication(new TestingAuthenticationToken(principal, null, "ROLE_PLAYER"))))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("METHOD_NOT_ALLOWED"))
                .andExpect(jsonPath("$.traceId").isNotEmpty());
    }

    @Test
    void concurrentDuplicateCreateAllowsOnlyOne() throws Exception {
        var playerId = UUID.randomUUID();
        var principal = new PlayerPrincipal(playerId, "ConcurrentPlayer", "HUMAN");
        var body = objectMapper.writeValueAsString(
                new CreateSubscriptionRequest("PRICE_ABOVE", "STONKS", 15000L, false));

        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var latch = new java.util.concurrent.CountDownLatch(1);
            java.util.concurrent.Callable<Integer> call = () -> {
                latch.await();
                return mockMvc.perform(post("/api/subscriptions")
                                .with(authentication(new TestingAuthenticationToken(principal, null, "ROLE_PLAYER")))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body))
                        .andReturn().getResponse().getStatus();
            };
            var f1 = pool.submit(call);
            var f2 = pool.submit(call);
            latch.countDown();
            var statuses = java.util.List.of(f1.get(), f2.get());
            assertThat(statuses).containsExactlyInAnyOrder(201, 409);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void marketPriceSubscriptionsSupportCrudValidationAndCoexistWithTradeAlerts() throws Exception {
        var playerId = UUID.randomUUID();
        var principal = new PlayerPrincipal(playerId, "MarketPlayer", "HUMAN");

        // Create MARKET_PRICE_ABOVE (201) and PRICE_ABOVE (201) with same ticker and threshold
        mockMvc.perform(post("/api/subscriptions")
                        .with(authentication(new TestingAuthenticationToken(principal, null, "ROLE_PLAYER")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new CreateSubscriptionRequest("MARKET_PRICE_ABOVE", "STONKS", 15000L, false))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.type").value("MARKET_PRICE_ABOVE"));

        mockMvc.perform(post("/api/subscriptions")
                        .with(authentication(new TestingAuthenticationToken(principal, null, "ROLE_PLAYER")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new CreateSubscriptionRequest("PRICE_ABOVE", "STONKS", 15000L, false))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.type").value("PRICE_ABOVE"));

        // Duplicate MARKET_PRICE_ABOVE -> 409
        mockMvc.perform(post("/api/subscriptions")
                        .with(authentication(new TestingAuthenticationToken(principal, null, "ROLE_PLAYER")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new CreateSubscriptionRequest("MARKET_PRICE_ABOVE", "STONKS", 15000L, false))))
                .andExpect(status().isConflict());

        // Validation errors -> 400
        mockMvc.perform(post("/api/subscriptions")
                        .with(authentication(new TestingAuthenticationToken(principal, null, "ROLE_PLAYER")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new CreateSubscriptionRequest("MARKET_PRICE_BELOW", null, 15000L, false))))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/subscriptions")
                        .with(authentication(new TestingAuthenticationToken(principal, null, "ROLE_PLAYER")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new CreateSubscriptionRequest("MARKET_PRICE_BELOW", "STONKS", 0L, false))))
                .andExpect(status().isBadRequest());

        // Create MARKET_PRICE_BELOW, list both, then delete
        var createBelow = mockMvc.perform(post("/api/subscriptions")
                        .with(authentication(new TestingAuthenticationToken(principal, null, "ROLE_PLAYER")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new CreateSubscriptionRequest("MARKET_PRICE_BELOW", "STONKS", 12000L, true))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.oneShot").value(true))
                .andReturn();
        var belowSub = objectMapper.readValue(
                createBelow.getResponse().getContentAsString(), SubscriptionResponse.class);

        mockMvc.perform(get("/api/subscriptions")
                        .with(authentication(new TestingAuthenticationToken(principal, null, "ROLE_PLAYER"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3));

        mockMvc.perform(delete("/api/subscriptions/{id}", belowSub.id())
                        .with(authentication(new TestingAuthenticationToken(principal, null, "ROLE_PLAYER"))))
                .andExpect(status().isNoContent());
    }
}

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "notification.telegram.bot-username=@lolance_notify_bot")
class TelegramApiIT extends AbstractIT {

    @Autowired
    MockMvc mockMvc;

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    @Test
    void getLinkReturnsCodeForNewPlayer() throws Exception {
        var playerId = UUID.randomUUID();
        var principal = new PlayerPrincipal(playerId, "TestPlayer", "HUMAN");

        var result = mockMvc.perform(get("/api/telegram/link")
                        .with(authentication(new TestingAuthenticationToken(principal, null, "ROLE_PLAYER"))))
                .andExpect(status().isOk())
                .andReturn();

        var response = objectMapper.readValue(
                result.getResponse().getContentAsString(), TelegramLinkResponse.class);

        assertThat(response).isNotNull();
        assertThat(response.code()).isNotNull();
        assertThat(response.code()).hasSize(8);
        assertThat(response.expiresAt()).isNotNull();
        assertThat(response.botUsername()).isEqualTo("lolance_notify_bot");

        // Second GET returns the same active code without rotating it
        var secondResult = mockMvc.perform(get("/api/telegram/link")
                        .with(authentication(new TestingAuthenticationToken(principal, null, "ROLE_PLAYER"))))
                .andExpect(status().isOk())
                .andReturn();
        var secondResponse = objectMapper.readValue(
                secondResult.getResponse().getContentAsString(), TelegramLinkResponse.class);
        assertThat(secondResponse.code()).isEqualTo(response.code());

        // POST explicitly rotates the code
        var rotatedResult = mockMvc.perform(post("/api/telegram/link")
                        .with(authentication(new TestingAuthenticationToken(principal, null, "ROLE_PLAYER"))))
                .andExpect(status().isCreated())
                .andReturn();
        var rotatedResponse = objectMapper.readValue(
                rotatedResult.getResponse().getContentAsString(), TelegramLinkResponse.class);
        assertThat(rotatedResponse.code()).isNotEqualTo(response.code());
    }

    @Test
    void generateLinkCreatesNewCode() throws Exception {
        var playerId = UUID.randomUUID();
        var principal = new PlayerPrincipal(playerId, "TestPlayer", "HUMAN");

        var result = mockMvc.perform(post("/api/telegram/link")
                        .with(authentication(new TestingAuthenticationToken(principal, null, "ROLE_PLAYER"))))
                .andExpect(status().isCreated())
                .andReturn();

        var response = objectMapper.readValue(
                result.getResponse().getContentAsString(), TelegramLinkResponse.class);

        assertThat(response).isNotNull();
        assertThat(response.code()).isNotNull();
        assertThat(response.code()).hasSize(8);
        assertThat(response.botUsername()).isEqualTo("lolance_notify_bot");
    }

    @Test
    void statusIncludesNormalizedBotUsername() throws Exception {
        var playerId = UUID.randomUUID();
        var principal = new PlayerPrincipal(playerId, "TestPlayer", "HUMAN");

        mockMvc.perform(get("/api/telegram/status")
                        .with(authentication(new TestingAuthenticationToken(principal, null, "ROLE_PLAYER"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.linked").value(false))
                .andExpect(jsonPath("$.botUsername").value("lolance_notify_bot"));
    }
}
