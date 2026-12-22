package com.lolance.memeservice.integration;

import com.lolance.memeservice.dto.CreateMemeRequest;
import com.lolance.memeservice.dto.MemeResponse;
import com.lolance.memeservice.dto.SpecReactionRequest;
import com.lolance.memeservice.event.KafkaTopics;
import com.lolance.memeservice.event.ReactionType;
import com.lolance.memeservice.model.OutboxEvent;
import com.lolance.memeservice.model.enums.MemeStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.HttpClientErrorException;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MemeCatalogIntegrationTest extends BaseIntegrationTest {

    @Test
    @DisplayName("Should create meme in Postgres, query by ticker and batch, and publish MemeListed")
    @SuppressWarnings("unchecked")
    void createMeme_shouldPersistAndPublishMemeListed() {
        CreateMemeRequest request = new CreateMemeRequest(
            "DOGE",
            "Doge to the Moon",
            "Classic crypto meme",
            "doge.webp",
            "image/webp",
            2048L,
            Set.of("crypto", "classic")
        );

        MemeResponse created = restClient.post()
            .uri("/api/v1/memes")
            .header("X-Internal-Token", TEST_INTERNAL_TOKEN)
            .body(request)
            .retrieve()
            .body(MemeResponse.class);

        assertThat(created).isNotNull();
        assertThat(created.ticker()).isEqualTo("DOGE");

        MemeResponse byTicker = restClient.get()
            .uri("/api/memes/doge")
            .retrieve()
            .body(MemeResponse.class);
        assertThat(byTicker).isNotNull();
        assertThat(byTicker.id()).isEqualTo(created.id());

        List<MemeResponse> batch = restClient.get()
            .uri("/api/memes/batch?tickers=DOGE,MISSING")
            .retrieve()
            .body(new ParameterizedTypeReference<>() {});
        assertThat(batch).hasSize(1);
        assertThat(batch.getFirst().ticker()).isEqualTo("DOGE");

        List<OutboxEvent> outboxEvents = outboxEventRepository.findAll();
        assertThat(outboxEvents)
            .anySatisfy(event -> {
                assertThat(event.getTopic()).isEqualTo(KafkaTopics.MEMES);
                assertThat(event.getEventKey()).isEqualTo("DOGE");
                assertThat(event.getEventType()).isEqualTo("MemeListed");
            });
    }

    @Test
    @DisplayName("Should accept reactions for active meme and return 409 Conflict after manual delist")
    @SuppressWarnings("unchecked")
    void reactionsAndManualDelist_shouldFollowLifecycle() {
        CreateMemeRequest request = new CreateMemeRequest(
            "CAPY",
            "Capybara Chill",
            null,
            "capy.webp",
            "image/webp",
            1024L,
            Set.of("animals")
        );
        restClient.post()
            .uri("/api/v1/memes")
            .header("X-Internal-Token", TEST_INTERNAL_TOKEN)
            .body(request)
            .retrieve()
            .toBodilessEntity();

        ResponseEntity<Void> reactionResp = restClient.post()
            .uri("/api/memes/CAPY/reactions")
            .header("X-Internal-Token", TEST_INTERNAL_TOKEN)
            .body(new SpecReactionRequest(ReactionType.LIKE, 42, "crowd-simulator"))
            .retrieve()
            .toBodilessEntity();
        assertThat(reactionResp.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);

        ResponseEntity<Void> delistResp = restClient.post()
            .uri("/admin/memes/CAPY/delist")
            .header("X-Admin-Token", TEST_ADMIN_TOKEN)
            .retrieve()
            .toBodilessEntity();
        assertThat(delistResp.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

        assertThat(memeRepository.findByTicker("CAPY"))
            .get()
            .satisfies(m -> assertThat(m.getStatus()).isEqualTo(MemeStatus.ARCHIVED));

        assertThatThrownBy(() -> restClient.post()
            .uri("/api/memes/CAPY/reactions")
            .header("X-Internal-Token", TEST_INTERNAL_TOKEN)
            .body(new SpecReactionRequest(ReactionType.VIEW, 10, "crowd-simulator"))
            .retrieve()
            .toBodilessEntity())
            .isInstanceOf(HttpClientErrorException.Conflict.class);

        List<OutboxEvent> outboxEvents = outboxEventRepository.findAll();
        assertThat(outboxEvents)
            .extracting(OutboxEvent::getEventType)
            .contains("MemeListed", "HypeEvent", "MemeDelisted");
    }
}
