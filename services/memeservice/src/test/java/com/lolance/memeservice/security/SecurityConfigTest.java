package com.lolance.memeservice.security;

import com.lolance.memeservice.controller.MemeController;
import com.lolance.memeservice.controller.MemeIngestionController;
import com.lolance.memeservice.controller.SpecMemeController;
import com.lolance.memeservice.dto.MemeCommentResponse;
import com.lolance.memeservice.dto.MemeResponse;
import com.lolance.memeservice.integration.hypenews.HypeNewsSyncService;
import com.lolance.memeservice.integration.starter.StarterMemeLoader;
import com.lolance.memeservice.model.enums.ForecastDirection;
import com.lolance.memeservice.model.enums.MemeSource;
import com.lolance.memeservice.model.enums.MemeStatus;
import com.lolance.memeservice.model.enums.TrendPhase;
import com.lolance.memeservice.service.MemeService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Page;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {
    MemeController.class,
    MemeIngestionController.class,
    SpecMemeController.class
})
@Import(SecurityConfig.class)
@TestPropertySource(properties = {
    "lolance.security.internal-token=test-internal-token",
    "lolance.security.admin-token=test-admin-token",
    "lolance.security.api-key.mode=disabled",
    "meme.reactions.require-token=true"
})
class SecurityConfigTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private MemeService memeService;

    @MockitoBean
    private HypeNewsSyncService hypeNewsSyncService;

    @MockitoBean
    private StarterMemeLoader starterMemeLoader;

    @MockitoBean
    private ApiKeyVerifier apiKeyVerifier;

    @Test
    void publicReadEndpoints_areAccessibleWithoutAuthentication_andIncludeSecurityHeaders() throws Exception {
        when(memeService.getMemeByIdOrTicker("STONKS")).thenReturn(sampleMeme("STONKS"));
        when(memeService.getNews(eq(null), any())).thenReturn(Page.empty());

        mockMvc.perform(get("/api/memes/STONKS"))
            .andExpect(status().isOk())
            .andExpect(header().string("X-Content-Type-Options", "nosniff"))
            .andExpect(header().string("X-Frame-Options", "DENY"));

        mockMvc.perform(get("/api/news"))
            .andExpect(status().isOk());
    }

    @Test
    void adminEndpoints_requireAdminToken_andReturnProblemJsonOn401And403() throws Exception {
        mockMvc.perform(post("/admin/sync/news"))
            .andExpect(status().isUnauthorized())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
            .andExpect(jsonPath("$.code").value("UNAUTHORIZED"))
            .andExpect(jsonPath("$.status").value(401));

        mockMvc.perform(post("/admin/sync/news")
                .header(StaticTokenFilter.INTERNAL_TOKEN_HEADER, "test-internal-token"))
            .andExpect(status().isForbidden())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
            .andExpect(jsonPath("$.code").value("FORBIDDEN"))
            .andExpect(jsonPath("$.status").value(403));

        when(hypeNewsSyncService.syncNews()).thenReturn(3);
        mockMvc.perform(post("/admin/sync/news")
                .header(StaticTokenFilter.ADMIN_TOKEN_HEADER, "test-admin-token"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.synced").value(3));
    }

    @Test
    void reactionsEndpoint_requiresInternalTokenWhenEnabled() throws Exception {
        String body = """
            {"type":"LIKE","count":5,"source":"crowd-simulator"}
            """;

        mockMvc.perform(post("/api/memes/STONKS/reactions")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
            .andExpect(status().isUnauthorized());

        when(apiKeyVerifier.verify("player-key"))
            .thenReturn(Optional.of(new PlayerPrincipal(UUID.randomUUID(), "Alice", "PLAYER")));

        mockMvc.perform(post("/api/memes/STONKS/reactions")
                .header(ApiKeyAuthenticationFilter.API_KEY_HEADER, "player-key")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
            .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/memes/STONKS/reactions")
                .header(StaticTokenFilter.INTERNAL_TOKEN_HEADER, "test-internal-token")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
            .andExpect(status().isAccepted());
    }

    @Test
    void commentEndpoint_allowsAuthenticatedPlayer_andRejectsAnonymous() throws Exception {
        UUID memeId = UUID.randomUUID();
        UUID playerId = UUID.randomUUID();
        String body = """
            {"author":"Alice","text":"To the moon!"}
            """;

        mockMvc.perform(post("/api/v1/memes/{id}/comments", memeId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
            .andExpect(status().isUnauthorized());

        when(apiKeyVerifier.verify("player-key"))
            .thenReturn(Optional.of(new PlayerPrincipal(playerId, "Alice", "PLAYER")));
        when(memeService.addMemeComment(eq(memeId), any()))
            .thenReturn(new MemeCommentResponse(1L, "Alice", "To the moon!", Instant.now()));

        mockMvc.perform(post("/api/v1/memes/{id}/comments", memeId)
                .header(ApiKeyAuthenticationFilter.API_KEY_HEADER, "player-key")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.author").value("Alice"));
    }

    @Test
    void ingestAndDeleteEndpoints_requireInternalOrAdminRole() throws Exception {
        UUID memeId = UUID.randomUUID();

        mockMvc.perform(delete("/api/v1/memes/{id}", memeId))
            .andExpect(status().isUnauthorized());

        mockMvc.perform(delete("/api/v1/memes/{id}", memeId)
                .header(StaticTokenFilter.INTERNAL_TOKEN_HEADER, "test-internal-token"))
            .andExpect(status().isNoContent());
    }

    @Test
    void unknownPath_isDeniedByDefault() throws Exception {
        mockMvc.perform(get("/unknown/path"))
            .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/unknown/path")
                .header(StaticTokenFilter.ADMIN_TOKEN_HEADER, "test-admin-token"))
            .andExpect(status().isForbidden());
    }

    private static MemeResponse sampleMeme(String ticker) {
        Instant now = Instant.now();
        return new MemeResponse(
            UUID.randomUUID(),
            ticker,
            "Stonks",
            "Desc",
            "http://localhost:8080/image.webp",
            "image/webp",
            100L,
            MemeSource.STARTER,
            "ext-1",
            10.0,
            TrendPhase.STABLE,
            MemeStatus.ACTIVE,
            10L,
            2L,
            1L,
            0L,
            10.0,
            ForecastDirection.UP,
            Set.of("classic"),
            now,
            now
        );
    }
}
