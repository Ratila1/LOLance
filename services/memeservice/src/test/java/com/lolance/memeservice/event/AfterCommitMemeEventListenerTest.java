package com.lolance.memeservice.event;

import com.lolance.memeservice.model.OutboxEvent;
import com.lolance.memeservice.model.enums.DelistReason;
import com.lolance.memeservice.repository.OutboxEventRepository;
import io.lolance.contracts.Topics;
import io.lolance.contracts.events.HypeEvent;
import io.lolance.contracts.events.HypeEvent.ReactionType;
import io.lolance.contracts.events.MemeDelisted;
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
    private OutboxEventRepository outboxEventRepository;

    @Test
    void writesOutboxEventsBeforeCommitForMemeDelisted() {
        AfterCommitMemeEventListener listener = new AfterCommitMemeEventListener(
            outboxEventRepository,
            new ObjectMapper()
        );

        MemeDelisted event = MemeDelisted.of(UUID.randomUUID(), "STONKS", io.lolance.contracts.events.MemeDelisted.DelistReason.BANNED, UUID.randomUUID());
        listener.onBeforeCommitMemeDelisted(event);

        ArgumentCaptor<OutboxEvent> captor = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(outboxEventRepository, times(2)).save(captor.capture());

        assertThat(captor.getAllValues())
            .extracting(OutboxEvent::getTopic, OutboxEvent::getEventKey, OutboxEvent::getEventType)
            .containsExactlyInAnyOrder(
                org.assertj.core.groups.Tuple.tuple(Topics.MEMES, "STONKS", "MemeDelisted"),
                org.assertj.core.groups.Tuple.tuple(Topics.MEME_PUBLISH, "STONKS", "MemeDelisted"));
        assertThat(captor.getAllValues().get(0).getPayload())
            .contains("\"ticker\":\"STONKS\"")
            .contains("\"reason\":\"BANNED\"");
    }

    @Test
    void writesOutboxHypeEventsForNonZeroReactions() {
        AfterCommitMemeEventListener listener = new AfterCommitMemeEventListener(
            outboxEventRepository,
            new ObjectMapper()
        );

        listener.onMemeReacted(new MemeReacted(
            UUID.randomUUID(), "STONKS", 2L, 3L, 4L, "test"));

        ArgumentCaptor<OutboxEvent> captor = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(outboxEventRepository, times(3)).save(captor.capture());
        assertThat(captor.getAllValues())
            .extracting(OutboxEvent::getTopic, OutboxEvent::getEventKey, OutboxEvent::getEventType)
            .containsOnly(org.assertj.core.groups.Tuple.tuple(Topics.HYPE, "STONKS", "HypeEvent"));
    }

    @Test
    void writesOutboxHypeEventDirectlyWithTickerKey() {
        AfterCommitMemeEventListener listener = new AfterCommitMemeEventListener(
            outboxEventRepository,
            new ObjectMapper()
        );

        HypeEvent event = HypeEvent.of(UUID.randomUUID(), "DOGE", ReactionType.LIKE, 5L, "api");
        listener.onHypeEvent(event);

        ArgumentCaptor<OutboxEvent> captor = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(outboxEventRepository).save(captor.capture());
        OutboxEvent saved = captor.getValue();
        assertThat(saved.getId()).isEqualTo(event.eventId());
        assertThat(saved.getTopic()).isEqualTo(Topics.HYPE);
        assertThat(saved.getEventKey()).isEqualTo("DOGE");
        assertThat(saved.getEventType()).isEqualTo("HypeEvent");
        assertThat(saved.getPayload()).contains("\"ticker\":\"DOGE\"");
    }

    @Test
    void doesNotWriteHypeEventsWhenNoReaction() {
        AfterCommitMemeEventListener listener = new AfterCommitMemeEventListener(
            outboxEventRepository,
            new ObjectMapper()
        );

        listener.onMemeReacted(new MemeReacted(
            UUID.randomUUID(), "STONKS", 0L, 0L, 0L, "test"));

        verify(outboxEventRepository, never()).save(any());
    }
}
