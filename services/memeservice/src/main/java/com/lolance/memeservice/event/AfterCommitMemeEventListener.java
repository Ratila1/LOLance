package com.lolance.memeservice.event;

import com.lolance.memeservice.event.HypeEvent;
import com.lolance.memeservice.event.MemeReacted;
import com.lolance.memeservice.event.ReactionType;
import com.lolance.memeservice.model.OutboxEvent;
import com.lolance.memeservice.repository.OutboxEventRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@Slf4j
@Component
public class AfterCommitMemeEventListener {

    private final MemeEventPublisher eventPublisher;
    private final OutboxEventRepository outboxEventRepository;
    private final ObjectMapper objectMapper;
    private final boolean outboxEnabled;

    public AfterCommitMemeEventListener(
        MemeEventPublisher eventPublisher,
        OutboxEventRepository outboxEventRepository,
        ObjectMapper objectMapper,
        @Value("${meme.kafka.outbox-enabled:false}") boolean outboxEnabled
    ) {
        this.eventPublisher = eventPublisher;
        this.outboxEventRepository = outboxEventRepository;
        this.objectMapper = objectMapper;
        this.outboxEnabled = outboxEnabled;
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT, fallbackExecution = true)
    public void onBeforeCommitMemeListed(MemeListed event) {
        if (outboxEnabled) {
            saveOutbox(KafkaTopics.MEMES, event.ticker(), event);
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT, fallbackExecution = true)
    public void onBeforeCommitMemeDelisted(MemeDelisted event) {
        if (outboxEnabled) {
            saveOutbox(KafkaTopics.MEMES, event.ticker(), event);
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT, fallbackExecution = true)
    public void onBeforeCommitNewsPublished(NewsPublished event) {
        if (outboxEnabled) {
            String key = event.ticker() != null ? event.ticker() : event.newsId().toString();
            saveOutbox(KafkaTopics.NEWS, key, event);
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onMemeListed(MemeListed event) {
        if (!outboxEnabled) {
            eventPublisher.publishMemeListed(event);
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onMemeDelisted(MemeDelisted event) {
        if (!outboxEnabled) {
            eventPublisher.publishMemeDelisted(event);
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onNewsPublished(NewsPublished event) {
        if (!outboxEnabled) {
            eventPublisher.publishNewsPublished(event);
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onMemeReacted(MemeReacted event) {
        if (event.views() > 0) {
            eventPublisher.publishHypeEvent(HypeEvent.of(
                event.memeId(), event.ticker(), ReactionType.VIEW, event.views(), event.source()));
        }
        if (event.likes() > 0) {
            eventPublisher.publishHypeEvent(HypeEvent.of(
                event.memeId(), event.ticker(), ReactionType.LIKE, event.likes(), event.source()));
        }
        if (event.reposts() > 0) {
            eventPublisher.publishHypeEvent(HypeEvent.of(
                event.memeId(), event.ticker(), ReactionType.REPOST, event.reposts(), event.source()));
        }
    }

    private void saveOutbox(String topic, String key, MemexEvent event) {
        try {
            String payload = objectMapper.writeValueAsString(event);
            outboxEventRepository.save(OutboxEvent.builder()
                .id(event.eventId())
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
