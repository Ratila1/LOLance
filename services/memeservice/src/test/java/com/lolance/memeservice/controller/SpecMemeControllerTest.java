package com.lolance.memeservice.controller;

import com.lolance.memeservice.dto.MemeResponse;
import com.lolance.memeservice.dto.NewsResponse;
import com.lolance.memeservice.exception.GlobalExceptionHandler;
import com.lolance.memeservice.exception.MemeDelistedException;
import com.lolance.memeservice.exception.MemeNotFoundException;
import com.lolance.memeservice.integration.hypenews.HypeNewsSyncService;
import com.lolance.memeservice.integration.starter.StarterMemeLoader;
import com.lolance.memeservice.model.enums.ForecastDirection;
import com.lolance.memeservice.model.enums.MemeSource;
import com.lolance.memeservice.model.enums.MemeStatus;
import com.lolance.memeservice.model.enums.NewsType;
import com.lolance.memeservice.model.enums.TrendPhase;
import com.lolance.memeservice.service.MemeService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.web.PageableHandlerMethodArgumentResolver;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class SpecMemeControllerTest {

    @Mock
    private MemeService memeService;
    @Mock
    private HypeNewsSyncService hypeNewsSyncService;
    @Mock
    private StarterMemeLoader starterMemeLoader;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new SpecMemeController(memeService, hypeNewsSyncService, starterMemeLoader))
            .setControllerAdvice(new GlobalExceptionHandler())
            .setCustomArgumentResolvers(new PageableHandlerMethodArgumentResolver())
            .build();
    }

    @Test
    void getMemeByTickerReturnsOk() throws Exception {
        MemeResponse response = sampleMeme("STONKS");
        when(memeService.getMemeByIdOrTicker("STONKS")).thenReturn(response);

        mockMvc.perform(get("/api/memes/STONKS"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.ticker").value("STONKS"));
    }

    @Test
    void getMemesBatchReturnsList() throws Exception {
        when(memeService.getMemesBatch(List.of("STONKS", "PEPE")))
            .thenReturn(List.of(sampleMeme("STONKS"), sampleMeme("PEPE")));

        mockMvc.perform(get("/api/memes/batch").param("tickers", "STONKS", "PEPE"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(2));
    }

    @Test
    void publishReactionReturnsAccepted() throws Exception {
        doNothing().when(memeService).publishReactionEvent(eq("STONKS"), any());

        mockMvc.perform(post("/api/memes/STONKS/reactions")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"type":"LIKE","count":25,"source":"crowd-simulator"}
                    """))
            .andExpect(status().isAccepted());

        verify(memeService).publishReactionEvent(eq("STONKS"), any());
    }

    @Test
    void publishReactionReturnsConflictWhenDelisted() throws Exception {
        doThrow(new MemeDelistedException("STONKS"))
            .when(memeService).publishReactionEvent(eq("STONKS"), any());

        mockMvc.perform(post("/api/memes/STONKS/reactions")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"type":"VIEW","count":10,"source":"crowd-simulator"}
                    """))
            .andExpect(status().isConflict())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
            .andExpect(jsonPath("$.code").value("MEME_DELISTED"))
            .andExpect(jsonPath("$.status").value(409));
    }

    @Test
    void publishReactionReturnsNotFoundWhenUnknown() throws Exception {
        doThrow(new MemeNotFoundException("UNKNOWN"))
            .when(memeService).publishReactionEvent(eq("UNKNOWN"), any());

        mockMvc.perform(post("/api/memes/UNKNOWN/reactions")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"type":"VIEW","count":10}
                    """))
            .andExpect(status().isNotFound())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
            .andExpect(jsonPath("$.code").value("MEME_NOT_FOUND"))
            .andExpect(jsonPath("$.status").value(404));
    }

    @Test
    void getNewsReturnsPagedItems() throws Exception {
        NewsResponse news = new NewsResponse(
            UUID.randomUUID(), "ms-011", UUID.randomUUID(), "STONKS",
            NewsType.BANNED, "Stonks banned", "Desc", Instant.now()
        );
        when(memeService.getNews(eq("STONKS"), any()))
            .thenReturn(new PageImpl<>(List.of(news), PageRequest.of(0, 20), 1));

        mockMvc.perform(get("/api/news").param("ticker", "STONKS"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.content[0].ticker").value("STONKS"))
            .andExpect(jsonPath("$.content[0].newsType").value("BANNED"));
    }

    @Test
    void adminSyncNewsAndDelistWork() throws Exception {
        when(hypeNewsSyncService.syncNews()).thenReturn(3);
        doNothing().when(memeService).delistMeme("STONKS");

        mockMvc.perform(post("/admin/sync/news"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.synced").value(3));

        mockMvc.perform(post("/admin/memes/STONKS/delist"))
            .andExpect(status().isNoContent());
    }

    private MemeResponse sampleMeme(String ticker) {
        return new MemeResponse(
            UUID.randomUUID(),
            ticker,
            "Title " + ticker,
            "Desc",
            "http://localhost:8080/api/v1/memes/1/image",
            "image/webp",
            1024L,
            MemeSource.STARTER,
            null,
            10.0,
            TrendPhase.STABLE,
            MemeStatus.ACTIVE,
            0L,
            0L,
            0L,
            0L,
            10.0,
            ForecastDirection.STABLE,
            Set.of("classic"),
            Instant.now(),
            Instant.now()
        );
    }
}
