package com.lolance.memeservice.controller;

import com.lolance.memeservice.dto.CreateMemeCommentRequest;
import com.lolance.memeservice.dto.MemeAnalyticsResponse;
import com.lolance.memeservice.dto.MemeCommentResponse;
import com.lolance.memeservice.dto.MemeDetailResponse;
import com.lolance.memeservice.dto.MemeReactionRequest;
import com.lolance.memeservice.dto.MemeResponse;
import com.lolance.memeservice.dto.ViralitySnapshotResponse;
import com.lolance.memeservice.exception.DuplicateMemeException;
import com.lolance.memeservice.exception.GlobalExceptionHandler;
import com.lolance.memeservice.exception.MemeNotFoundException;
import com.lolance.memeservice.model.enums.ForecastDirection;
import com.lolance.memeservice.model.enums.MemeSource;
import com.lolance.memeservice.model.enums.MemeStatus;
import com.lolance.memeservice.model.enums.TrendPhase;
import com.lolance.memeservice.service.MemeService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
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
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class MemeControllerTest {

    @Mock
    private MemeService memeService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new MemeController(memeService))
            .setControllerAdvice(new GlobalExceptionHandler())
            .setCustomArgumentResolvers(new PageableHandlerMethodArgumentResolver())
            .build();
    }

    @Test
    void getMemes_returnsPagedMemes() throws Exception {
        UUID id = UUID.randomUUID();
        MemeResponse item = sampleMeme(id, "STONKS");
        when(memeService.getMemes(eq(Set.of("classic")), any(Pageable.class)))
            .thenReturn(new PageImpl<>(List.of(item), PageRequest.of(0, 20), 1));

        mockMvc.perform(get("/api/v1/memes").param("tags", "classic"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.content[0].id").value(id.toString()))
            .andExpect(jsonPath("$.content[0].ticker").value("STONKS"));
    }

    @Test
    void getMeme_whenNotFound_returns404() throws Exception {
        UUID id = UUID.randomUUID();
        when(memeService.getMeme(id)).thenThrow(new MemeNotFoundException(id));

        mockMvc.perform(get("/api/v1/memes/{id}", id))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.status").value(404));
    }

    @Test
    void getMemeDetail_withInvalidHistoryLimit_returns400() throws Exception {
        UUID id = UUID.randomUUID();

        mockMvc.perform(get("/api/v1/memes/{id}/detail", id).param("historyLimit", "0"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.status").value(400));
    }

    @Test
    void getMemeDetail_returnsDetail() throws Exception {
        UUID id = UUID.randomUUID();
        MemeDetailResponse detail = new MemeDetailResponse(
            sampleMeme(id, "STONKS"),
            List.of(new ViralitySnapshotResponse(1L, 12.5, 2.5, 120L, 15L, TrendPhase.RISING, Instant.now()))
        );
        when(memeService.getMemeDetail(id, 10)).thenReturn(detail);

        mockMvc.perform(get("/api/v1/memes/{id}/detail", id).param("historyLimit", "10"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.meme.ticker").value("STONKS"))
            .andExpect(jsonPath("$.history[0].viralityScore").value(12.5));
    }

    @Test
    void getViralityHistory_returnsSnapshots() throws Exception {
        UUID id = UUID.randomUUID();
        when(memeService.getViralityHistory(id, 50))
            .thenReturn(List.of(new ViralitySnapshotResponse(1L, 10.0, 0.0, 100L, 10L, TrendPhase.STABLE, Instant.now())));

        mockMvc.perform(get("/api/v1/memes/{id}/virality", id))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0].phase").value("STABLE"));
    }

    @Test
    void getMemeImage_returnsBinaryWithContentType() throws Exception {
        UUID id = UUID.randomUUID();
        byte[] bytes = new byte[]{1, 2, 3, 4};
        when(memeService.getMemeImage(id))
            .thenReturn(new MemeService.MemeImageData(new ByteArrayResource(bytes), "image/webp"));

        mockMvc.perform(get("/api/v1/memes/{id}/image", id))
            .andExpect(status().isOk())
            .andExpect(header().string("Content-Type", "image/webp"))
            .andExpect(content().bytes(bytes));
    }

    @Test
    void createMeme_returns201() throws Exception {
        UUID id = UUID.randomUUID();
        when(memeService.createMeme(any())).thenReturn(sampleMeme(id, "DOGE"));

        String body = """
            {
              "ticker": "DOGE",
              "title": "Doge",
              "imagePath": "doge.webp",
              "contentType": "image/webp",
              "tags": ["classic"]
            }
            """;

        mockMvc.perform(post("/api/v1/memes")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.ticker").value("DOGE"));
    }

    @Test
    void createMeme_whenDuplicateTicker_returns409() throws Exception {
        when(memeService.createMeme(any())).thenThrow(new DuplicateMemeException("Meme with ticker already exists: DOGE"));

        String body = """
            {
              "ticker": "DOGE",
              "title": "Doge",
              "imagePath": "doge.webp",
              "contentType": "image/webp"
            }
            """;

        mockMvc.perform(post("/api/v1/memes")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.status").value(409));
    }

    @Test
    void createMeme_whenInvalidBody_returns400() throws Exception {
        mockMvc.perform(post("/api/v1/memes")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("VALIDATION"))
            .andExpect(jsonPath("$.detail").isNotEmpty());
    }

    @Test
    void archiveMeme_returns204() throws Exception {
        UUID id = UUID.randomUUID();
        doNothing().when(memeService).archiveMeme(id);

        mockMvc.perform(delete("/api/v1/memes/{id}", id))
            .andExpect(status().isNoContent());

        verify(memeService).archiveMeme(id);
    }

    @Test
    void getMemeAnalytics_returnsAnalytics() throws Exception {
        UUID id = UUID.randomUUID();
        MemeAnalyticsResponse analytics = new MemeAnalyticsResponse(
            id,
            "CAPY",
            1200L,
            248L,
            42L,
            18L,
            88.5,
            TrendPhase.PEAK,
            94.2,
            ForecastDirection.UP,
            List.of()
        );
        when(memeService.getMemeAnalytics(id, 20)).thenReturn(analytics);

        mockMvc.perform(get("/api/v1/memes/{id}/analytics", id))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.viewsCount").value(1200))
            .andExpect(jsonPath("$.likesCount").value(248))
            .andExpect(jsonPath("$.repostsCount").value(42))
            .andExpect(jsonPath("$.commentsCount").value(18))
            .andExpect(jsonPath("$.forecastDirection").value("UP"));
    }

    @Test
    void getMemeComments_returnsPage() throws Exception {
        UUID id = UUID.randomUUID();
        MemeCommentResponse comment = new MemeCommentResponse(1L, "@capy", "Топ мем!", Instant.now());
        when(memeService.getMemeComments(eq(id), any(Pageable.class)))
            .thenReturn(new PageImpl<>(List.of(comment), PageRequest.of(0, 20), 1));

        mockMvc.perform(get("/api/v1/memes/{id}/comments", id))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.content[0].author").value("@capy"))
            .andExpect(jsonPath("$.content[0].text").value("Топ мем!"));
    }

    @Test
    void addMemeComment_returns201() throws Exception {
        UUID id = UUID.randomUUID();
        MemeCommentResponse comment = new MemeCommentResponse(2L, "@user", "Огонь", Instant.now());
        when(memeService.addMemeComment(eq(id), any(CreateMemeCommentRequest.class))).thenReturn(comment);

        mockMvc.perform(post("/api/v1/memes/{id}/comments", id)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"author\":\"@user\",\"text\":\"Огонь\"}"))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.author").value("@user"));
    }

    @Test
    void recordReactions_updatesAnalytics() throws Exception {
        UUID id = UUID.randomUUID();
        MemeAnalyticsResponse analytics = new MemeAnalyticsResponse(
            id,
            "CAPY",
            100L,
            10L,
            5L,
            0L,
            12.0,
            TrendPhase.RISING,
            15.0,
            ForecastDirection.UP,
            List.of()
        );
        when(memeService.recordReactions(eq(id), any(MemeReactionRequest.class))).thenReturn(analytics);

        mockMvc.perform(post("/api/v1/memes/{id}/reactions", id)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"views\":100,\"likes\":10,\"reposts\":5}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.likesCount").value(10))
            .andExpect(jsonPath("$.repostsCount").value(5));
    }

    private static MemeResponse sampleMeme(UUID id, String ticker) {
        Instant now = Instant.now();
        return new MemeResponse(
            id,
            ticker,
            "Sample Meme",
            "Description",
            "http://localhost:8080/api/v1/memes/" + id + "/image",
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
            now,
            now
        );
    }
}
