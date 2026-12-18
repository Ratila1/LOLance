package com.lolance.memeservice.event;

import com.lolance.memeservice.model.OutboxEvent;
import com.lolance.memeservice.model.enums.DelistReason;
import com.lolance.memeservice.repository.OutboxEventRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class AfterCommitMemeEventListenerTest {

    @Mock
    private MemeEventPublisher eventPublisher;
    @Mock
    private OutboxEventRepository outboxEventRepository;

    @Test
    void writesOutboxEventBeforeCommitWhenOutboxEnabled() {
        AfterCommitMemeEventListener listener = new AfterCommitMemeEventListener(
            eventPublisher,
            outboxEventRepository,
            new ObjectMapper(),
            true
        );

        MemeDelisted event = MemeDelisted.of(UUID.randomUUID(), "STONKS", DelistReason.BANNED, UUID.randomUUID());
        listener.onBeforeCommitMemeDelisted(event);
        listener.onMemeDelisted(event);

        ArgumentCaptor<OutboxEvent> captor = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(outboxEventRepository).save(captor.capture());
        verify(eventPublisher, never()).publishMemeDelisted(any());

        OutboxEvent saved = captor.getValue();
        assertThat(saved.getId()).isEqualTo(event.eventId());
        assertThat(saved.getTopic()).isEqualTo(KafkaTopics.MEMES);
        assertThat(saved.getEventKey()).isEqualTo("STONKS");
        assertThat(saved.getEventType()).isEqualTo("MemeDelisted");
        assertThat(saved.getPayload()).contains("\"ticker\":\"STONKS\"").contains("\"reason\":\"BANNED\"");
    }

    @Test
    void publishesDirectlyAfterCommitWhenOutboxDisabled() {
        AfterCommitMemeEventListener listener = new AfterCommitMemeEventListener(
            eventPublisher,
            outboxEventRepository,
            new ObjectMapper(),
            false
        );

        MemeDelisted event = MemeDelisted.of(UUID.randomUUID(), "STONKS", DelistReason.MANUAL, null);
        listener.onBeforeCommitMemeDelisted(event);
        listener.onMemeDelisted(event);

        verify(outboxEventRepository, never()).save(any());
        verify(eventPublisher).publishMemeDelisted(event);
    }

    @Test
    void publishesHypeEventsForNonZeroReactions() {
        AfterCommitMemeEventListener listener = new AfterCommitMemeEventListener(
            eventPublisher,
            outboxEventRepository,
            new ObjectMapper(),
            false
        );

        listener.onMemeReacted(new MemeReacted(
            UUID.randomUUID(), "STONKS", 2L, 3L, 4L, "test"));

        ArgumentCaptor<HypeEvent> captor = ArgumentCaptor.forClass(HypeEvent.class);
        verify(eventPublisher, times(3)).publishHypeEvent(captor.capture());
        assertThat(captor.getAllValues())
            .extracting(HypeEvent::reactionType, HypeEvent::count)
            .containsExactlyInAnyOrder(
                org.assertj.core.groups.Tuple.tuple(ReactionType.VIEW, 2L),
                org.assertj.core.groups.Tuple.tuple(ReactionType.LIKE, 3L),
                org.assertj.core.groups.Tuple.tuple(ReactionType.REPOST, 4L));
    }

    @Test
    void doesNotPublishHypeEventsWhenNoReaction() {
        AfterCommitMemeEventListener listener = new AfterCommitMemeEventListener(
            eventPublisher,
            outboxEventRepository,
            new ObjectMapper(),
            false
        );

        listener.onMemeReacted(new MemeReacted(
            UUID.randomUUID(), "STONKS", 0L, 0L, 0L, "test"));

        verify(eventPublisher, never()).publishHypeEvent(any());
    }
}
