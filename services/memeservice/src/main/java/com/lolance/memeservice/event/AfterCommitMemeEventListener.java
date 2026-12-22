package com.lolance.memeservice.event;

import com.lolance.memeservice.model.OutboxEvent;
import com.lolance.memeservice.repository.OutboxEventRepository;
import io.lolance.contracts.Topics;
import io.lolance.contracts.events.HypeEvent;
import io.lolance.contracts.events.HypeEvent.ReactionType;
import io.lolance.contracts.events.MemeDelisted;
import io.lolance.contracts.events.MemeListed;
import io.lolance.contracts.events.MemexEvent;
import io.lolance.contracts.events.NewsPublished;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

@Slf4j
@Component
public class AfterCommitMemeEventListener {

    private final OutboxEventRepository outboxEventRepository;
    private final ObjectMapper objectMapper;

    public AfterCommitMemeEventListener(
        OutboxEventRepository outboxEventRepository,
        ObjectMapper objectMapper
    ) {
        this.outboxEventRepository = outboxEventRepository;
        this.objectMapper = objectMapper;
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT, fallbackExecution = true)
    public void onBeforeCommitMemeListed(MemeListed event) {
        saveOutbox(Topics.MEMES, event.ticker(), event);
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT, fallbackExecution = true)
    public void onBeforeCommitMemeExchangePublish(MemeExchangePublishRequested request) {
        MemeListed event = request.event();
        saveOutbox(Topics.MEME_PUBLISH, event.ticker(), event);
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT, fallbackExecution = true)
    public void onBeforeCommitMemeDelisted(MemeDelisted event) {
        saveOutbox(Topics.MEMES, event.ticker(), event);
        saveOutbox(Topics.MEME_PUBLISH, event.ticker(), event);
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT, fallbackExecution = true)
    public void onBeforeCommitNewsPublished(NewsPublished event) {
        String key = event.ticker() != null ? event.ticker() : event.newsId().toString();
        saveOutbox(Topics.NEWS, key, event);
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT, fallbackExecution = true)
    public void onHypeEvent(HypeEvent event) {
        saveOutbox(Topics.HYPE, event.ticker(), event);
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT, fallbackExecution = true)
    public void onMemeReacted(MemeReacted event) {
        if (event.views() > 0) {
            saveOutbox(Topics.HYPE, event.ticker(), HypeEvent.of(
                event.memeId(), event.ticker(), ReactionType.VIEW, event.views(), event.source()));
        }
        if (event.likes() > 0) {
            saveOutbox(Topics.HYPE, event.ticker(), HypeEvent.of(
                event.memeId(), event.ticker(), ReactionType.LIKE, event.likes(), event.source()));
        }
        if (event.reposts() > 0) {
            saveOutbox(Topics.HYPE, event.ticker(), HypeEvent.of(
                event.memeId(), event.ticker(), ReactionType.REPOST, event.reposts(), event.source()));
        }
    }

    private void saveOutbox(String topic, String key, MemexEvent event) {
        try {
            String payload = objectMapper.writeValueAsString(event);
            UUID outboxId = Topics.MEME_PUBLISH.equals(topic)
                ? UUID.nameUUIDFromBytes((event.eventId() + ":" + topic).getBytes(StandardCharsets.UTF_8))
                : event.eventId();
            outboxEventRepository.save(OutboxEvent.builder()
                .id(outboxId)
                .topic(topic)
                .eventKey(key)
                .eventType(event.eventType())
                .payload(payload)
                .build());
        } catch (JacksonException ex) {
            log.error("Failed to serialize outbox eventType={} eventId={}", event.eventType(), event.eventId(), ex);
            throw new IllegalStateException("Failed to serialize outbox event", ex);
        }
    }
}
