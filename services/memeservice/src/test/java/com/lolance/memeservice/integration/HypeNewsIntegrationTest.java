package com.lolance.memeservice.integration;

import com.github.tomakehurst.wiremock.client.WireMock;
import com.lolance.memeservice.event.KafkaTopics;
import com.lolance.memeservice.model.Meme;
import com.lolance.memeservice.model.enums.DelistReason;
import com.lolance.memeservice.model.enums.MemeSource;
import com.lolance.memeservice.model.enums.MemeStatus;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

class HypeNewsIntegrationTest extends BaseIntegrationTest {

    @Test
    @DisplayName("Should delist meme in Postgres and publish NewsPublished + MemeDelisted when HypeNews returns BANNED")
    @SuppressWarnings("unchecked")
    void syncNews_shouldDelistMemeAndPublishEvents_whenBannedNewsReceived() {
        Meme savedMeme = memeRepository.save(Meme.builder()
            .ticker("STONKS")
            .title("Stonks Guy")
            .imagePath("stonks.webp")
            .contentType("image/webp")
            .source(MemeSource.STARTER)
            .externalId("ms-011")
            .status(MemeStatus.ACTIVE)
            .build());

        UUID newsId = UUID.randomUUID();
        WIREMOCK.stubFor(WireMock.get(urlPathEqualTo("/news"))
            .withQueryParam("limit", equalTo("20"))
            .willReturn(aResponse()
                .withStatus(200)
                .withHeader("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                .withBody("""
                    {
                      "items": [
                        {
                          "newsId": "%s",
                          "externalMemeId": "ms-011",
                          "type": "BANNED",
                          "headline": "Stonks banned",
                          "description": "Removed by regulator",
                          "publishedAt": "2026-12-14T10:00:00Z"
                        }
                      ],
                      "nextCursor": "n-001"
                    }
                    """.formatted(newsId))));

        Map<String, Integer> result = restClient.post()
            .uri("/admin/sync/news")
            .header("X-Admin-Token", TEST_ADMIN_TOKEN)
            .retrieve()
            .body(new ParameterizedTypeReference<>() {});

        assertThat(result).containsEntry("synced", 1);

        Meme updatedMeme = memeRepository.findById(savedMeme.getId()).orElseThrow();
        assertThat(updatedMeme.getStatus()).isEqualTo(MemeStatus.ARCHIVED);
        assertThat(updatedMeme.getDelistReason()).isEqualTo(DelistReason.BANNED);
        assertThat(updatedMeme.getDelistedAt()).isNotNull();

        assertThat(newsItemRepository.findById(newsId)).isPresent();
        assertThat(checkpointRepository.findById("hype-news"))
            .get()
            .satisfies(cp -> assertThat(cp.getLastExternalId()).isEqualTo("n-001"));

        ArgumentCaptor<ProducerRecord<String, String>> recordCaptor = ArgumentCaptor.forClass(ProducerRecord.class);
        verify(kafkaTemplate, times(2)).send(recordCaptor.capture());

        List<ProducerRecord<String, String>> records = recordCaptor.getAllValues();
        assertThat(records)
            .extracting(ProducerRecord::topic)
            .containsExactlyInAnyOrder(KafkaTopics.NEWS, KafkaTopics.MEMES);

        ProducerRecord<String, String> delistedRecord = records.stream()
            .filter(r -> KafkaTopics.MEMES.equals(r.topic()))
            .findFirst()
            .orElseThrow();
        assertThat(delistedRecord.key()).isEqualTo("STONKS");
        assertThat(new String(delistedRecord.headers().lastHeader("event-type").value(), StandardCharsets.UTF_8))
            .isEqualTo("MemeDelisted");
        assertThat(delistedRecord.value()).contains("\"reason\":\"BANNED\"").contains(newsId.toString());
    }

    @Test
    @DisplayName("Should retry and degrade gracefully without advancing cursor when HypeNews returns 500")
    void syncNews_shouldRetryAndDegradeGracefully_whenHypeNewsFails() {
        WIREMOCK.stubFor(WireMock.get(urlPathEqualTo("/news"))
            .willReturn(aResponse().withStatus(500)));

        Map<String, Integer> result = restClient.post()
            .uri("/admin/sync/news")
            .header("X-Admin-Token", TEST_ADMIN_TOKEN)
            .retrieve()
            .body(new ParameterizedTypeReference<>() {});

        assertThat(result).containsEntry("synced", 0);
        assertThat(checkpointRepository.findById("hype-news")).isEmpty();
        WIREMOCK.verify(3, getRequestedFor(urlPathEqualTo("/news")));
    }

    @Test
    @DisplayName("Should return persisted news filtered by ticker via GET /api/news")
    void getNews_shouldReturnFilteredNewsFromPostgres() {
        memeRepository.save(Meme.builder()
            .ticker("PEPE")
            .title("Pepe")
            .imagePath("pepe.webp")
            .contentType("image/webp")
            .source(MemeSource.STARTER)
            .externalId("ms-022")
            .status(MemeStatus.ACTIVE)
            .build());

        UUID newsId = UUID.randomUUID();
        WIREMOCK.stubFor(WireMock.get(urlPathEqualTo("/news"))
            .willReturn(aResponse()
                .withStatus(200)
                .withHeader("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                .withBody("""
                    {
                      "items": [
                        {
                          "newsId": "%s",
                          "externalMemeId": "ms-022",
                          "type": "TRENDING",
                          "headline": "Pepe is trending",
                          "description": "Viral spike",
                          "publishedAt": "2026-12-14T11:00:00Z"
                        }
                      ],
                      "nextCursor": "n-002"
                    }
                    """.formatted(newsId))));

        restClient.post()
            .uri("/admin/sync/news")
            .header("X-Admin-Token", TEST_ADMIN_TOKEN)
            .retrieve()
            .toBodilessEntity();

        String body = restClient.get()
            .uri("/api/news?ticker=pepe")
            .retrieve()
            .body(String.class);

        assertThat(body).contains("Pepe is trending").contains("\"ticker\":\"PEPE\"");
    }
}
