package com.lolance.memeservice.service.impl;

import io.lolance.contracts.events.MemeDelisted;
import io.lolance.contracts.events.HypeEvent.ReactionType;
import com.lolance.memeservice.exception.MemeDelistedException;
import com.lolance.memeservice.model.enums.DelistReason;
import com.lolance.memeservice.model.enums.MemeStatus;
import com.lolance.memeservice.repository.MemeRepository;
import com.lolance.memeservice.repository.MemeRepository.MemeReactionRef;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ReactionBufferServiceTest {

    @Mock
    private MemeRepository memeRepository;

    @Mock
    private PlatformTransactionManager transactionManager;

    private ReactionBufferService service;

    @BeforeEach
    void setUp() {
        service = new ReactionBufferService(memeRepository, transactionManager);
    }

    @Test
    void enqueueReaction_cachesLookupAndFlushesAggregatedBatch() {
        when(transactionManager.getTransaction(any(TransactionDefinition.class)))
            .thenReturn(new SimpleTransactionStatus());
        UUID memeId = UUID.randomUUID();
        when(memeRepository.findReactionRefByTicker("CAPY"))
            .thenReturn(Optional.of(new MemeReactionRef(memeId, "CAPY", MemeStatus.ACTIVE)));

        service.enqueueReaction("capy", ReactionType.VIEW, 100);
        service.enqueueReaction("CAPY", ReactionType.VIEW, 50);
        service.enqueueReaction("CAPY", ReactionType.LIKE, 10);
        service.enqueueReaction("CAPY", ReactionType.REPOST, 2);

        verify(memeRepository, times(1)).findReactionRefByTicker("CAPY");

        service.flush();

        verify(memeRepository, times(1))
            .applyReactionDelta(eq(memeId), eq(150L), eq(10L), eq(2L), anyDouble(), anyDouble(), any());
    }

    @Test
    void onMemeDelisted_updatesCacheAndRejectsSubsequentReactions() {
        UUID memeId = UUID.randomUUID();
        when(memeRepository.findReactionRefByTicker("STONKS"))
            .thenReturn(Optional.of(new MemeReactionRef(memeId, "STONKS", MemeStatus.ACTIVE)));

        service.enqueueReaction("STONKS", ReactionType.VIEW, 10);
        service.onMemeDelisted(MemeDelisted.of(memeId, "STONKS", io.lolance.contracts.events.MemeDelisted.DelistReason.MANUAL, null));

        assertThatThrownBy(() -> service.enqueueReaction("STONKS", ReactionType.LIKE, 1))
            .isInstanceOf(MemeDelistedException.class);
    }

    @Test
    void flush_restoresDeltasWhenDatabaseUpdateFails() {
        when(transactionManager.getTransaction(any(TransactionDefinition.class)))
            .thenReturn(new SimpleTransactionStatus());
        UUID memeId = UUID.randomUUID();
        when(memeRepository.findReactionRefByTicker("DOGE"))
            .thenReturn(Optional.of(new MemeReactionRef(memeId, "DOGE", MemeStatus.ACTIVE)));
        doThrow(new RuntimeException("DB down"))
            .doReturn(1)
            .when(memeRepository)
            .applyReactionDelta(eq(memeId), eq(10L), eq(3L), eq(1L), anyDouble(), anyDouble(), any());

        service.enqueueReaction("DOGE", ReactionType.VIEW, 10);
        service.enqueueReaction("DOGE", ReactionType.LIKE, 3);
        service.enqueueReaction("DOGE", ReactionType.REPOST, 1);

        assertThatThrownBy(() -> service.flush())
            .isInstanceOf(RuntimeException.class)
            .hasMessageContaining("DB down");

        service.flush();

        verify(memeRepository, times(2))
            .applyReactionDelta(eq(memeId), eq(10L), eq(3L), eq(1L), anyDouble(), anyDouble(), any());
    }
}
