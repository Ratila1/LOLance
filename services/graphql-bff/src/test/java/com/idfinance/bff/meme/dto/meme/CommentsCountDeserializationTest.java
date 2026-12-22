package com.idfinance.bff.meme.dto.meme;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class CommentsCountDeserializationTest {

    private final JsonMapper mapper = JsonMapper.builder().build();

    @Test
    void missingCommentsCountDefaultsToZeroForMeme() {
        String json = """
                {
                  "id": "00000000-0000-0000-0000-000000000001",
                  "ticker": "TEST",
                  "title": "Title",
                  "imageUrl": "img",
                  "contentType": "image/png",
                  "source": "MANUAL",
                  "viralityScore": 1.0,
                  "trendPhase": "RISING",
                  "status": "ACTIVE",
                  "viewsCount": 1,
                  "likesCount": 2,
                  "repostsCount": 3,
                  "forecastScore": 4.0,
                  "forecastDirection": "UP",
                  "tags": [],
                  "createdAt": "2026-01-01T00:00:00Z",
                  "updatedAt": "2026-01-01T00:00:00Z"
                }
                """;

        MemeDto dto = mapper.readValue(json, MemeDto.class);

        assertThat(dto.commentsCount()).isZero();
        assertThat(dto.imageUrl()).isEqualTo("img");
    }

    @Test
    void imageUrlFromMemesServiceIsNormalizedToSameOriginPath() throws Exception {
        String json = """
                {
                  "id": "00000000-0000-0000-0000-000000000001",
                  "ticker": "TEST",
                  "title": "Title",
                  "imageUrl": "http://localhost:8080/api/v1/memes/00000000-0000-0000-0000-000000000001/image",
                  "contentType": "image/png",
                  "source": "MANUAL",
                  "viralityScore": 1.0,
                  "trendPhase": "RISING",
                  "status": "ACTIVE",
                  "viewsCount": 1,
                  "likesCount": 2,
                  "repostsCount": 3,
                  "forecastScore": 4.0,
                  "forecastDirection": "UP",
                  "tags": [],
                  "createdAt": "2026-01-01T00:00:00Z",
                  "updatedAt": "2026-01-01T00:00:00Z"
                }
                """;

        MemeDto dto = mapper.readValue(json, MemeDto.class);

        assertThat(dto.imageUrl()).isEqualTo("/api/v1/memes/00000000-0000-0000-0000-000000000001/image");
    }

    @Test
    void missingCommentsCountDefaultsToZeroForAnalytics() {
        String json = """
                {
                  "memeId": "00000000-0000-0000-0000-000000000001",
                  "ticker": "TEST",
                  "viewsCount": 1,
                  "likesCount": 2,
                  "repostsCount": 3,
                  "viralityScore": 12.0,
                  "trendPhase": "RISING",
                  "forecastScore": 20.0,
                  "forecastDirection": "UP",
                  "history": []
                }
                """;

        MemeAnalyticsDto dto = mapper.readValue(json, MemeAnalyticsDto.class);

        assertThat(dto.commentsCount()).isZero();
    }
}
