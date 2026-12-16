package com.lolance.memeservice.controller;

import com.lolance.memeservice.dto.MemeResponse;
import com.lolance.memeservice.exception.DuplicateMemeException;
import com.lolance.memeservice.exception.GlobalExceptionHandler;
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
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class MemeIngestionControllerTest {

    @Mock
    private MemeService memeService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new MemeIngestionController(memeService))
            .setControllerAdvice(new GlobalExceptionHandler())
            .build();
    }

    @Test
    void ingestMeme_returns201() throws Exception {
        UUID id = UUID.randomUUID();
        Instant now = Instant.now();
        MemeResponse response = new MemeResponse(
            id,
            "IT-123456",
            "IT Meme",
            "Funny",
            "http://localhost:8080/api/v1/memes/" + id + "/image",
            "image/webp",
            512L,
            MemeSource.TELEGRAM_ITHUMOR,
            "ithumor",
            10.0,
            TrendPhase.RISING,
            MemeStatus.ACTIVE,
            100L,
            15L,
            3L,
            2L,
            15.5,
            ForecastDirection.UP,
            Set.of("it"),
            now,
            now
        );
        when(memeService.ingestMeme(any())).thenReturn(response);

        String body = """
            {
              "externalId": "msg-42",
              "source": "TELEGRAM_ITHUMOR",
              "title": "IT Meme",
              "description": "Funny",
              "contentType": "image/webp",
              "imageBase64": "AQID"
            }
            """;

        mockMvc.perform(post("/api/v1/memes/ingest")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.ticker").value("IT-123456"))
            .andExpect(jsonPath("$.source").value("TELEGRAM_ITHUMOR"));
    }

    @Test
    void ingestMeme_whenDuplicate_returns409() throws Exception {
        when(memeService.ingestMeme(any()))
            .thenThrow(new DuplicateMemeException("Meme already ingested for externalId: msg-42"));

        String body = """
            {
              "externalId": "msg-42",
              "source": "TELEGRAM_ITHUMOR",
              "title": "IT Meme",
              "contentType": "image/webp",
              "imageBase64": "AQID"
            }
            """;

        mockMvc.perform(post("/api/v1/memes/ingest")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.status").value(409));
    }

    @Test
    void ingestMeme_whenInvalid_returns400() throws Exception {
        mockMvc.perform(post("/api/v1/memes/ingest")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("VALIDATION"))
            .andExpect(jsonPath("$.detail").isNotEmpty());
    }
}
