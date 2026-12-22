package com.lolance.memeservice.service.impl;

import com.lolance.memeservice.dto.CreateMemeRequest;
import com.lolance.memeservice.dto.IngestedMemeDto;
import com.lolance.memeservice.dto.MemeReactionRequest;
import com.lolance.memeservice.event.MemeReacted;
import com.lolance.memeservice.exception.DuplicateMemeException;
import com.lolance.memeservice.exception.MemeDelistedException;
import com.lolance.memeservice.exception.MemeStorageException;
import com.lolance.memeservice.integration.exchange.MemeListingPolicy;
import com.lolance.memeservice.mapper.MemeMapper;
import com.lolance.memeservice.model.Meme;
import com.lolance.memeservice.model.enums.MemeSource;
import com.lolance.memeservice.model.enums.MemeStatus;
import com.lolance.memeservice.repository.MemeRepository;
import com.lolance.memeservice.repository.MemeViralitySnapshotRepository;
import com.lolance.memeservice.repository.NewsItemRepository;
import com.lolance.memeservice.service.MemeStorageService;
import com.lolance.memeservice.service.TagService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MemeServiceImplTest {

    @Mock
    private MemeRepository memeRepository;

    @Mock
    private MemeViralitySnapshotRepository snapshotRepository;

    @Mock
    private NewsItemRepository newsItemRepository;

    @Mock
    private TagService tagService;

    @Mock
    private MemeStorageService storageService;

    @Mock
    private MemeMapper memeMapper;

    @Mock
    private ApplicationEventPublisher applicationEventPublisher;

    @Mock
    private ReactionBufferService reactionBufferService;

    @Mock
    private MemeListingPolicy listingPolicy;

    @Mock
    private MemeReadCache readCache;

    @InjectMocks
    private MemeServiceImpl service;

    @Test
    void recordReactionsPublishesMemeReactedWithCounts() {
        UUID id = UUID.randomUUID();
        Meme meme = Meme.builder()
            .ticker("STONKS")
            .title("Stonsk")
            .imagePath("stonks.png")
            .contentType("image/png")
            .source(MemeSource.STARTER)
            .status(MemeStatus.ACTIVE)
            .build();

        when(memeRepository.findWithTagsById(id)).thenReturn(Optional.of(meme));
        when(snapshotRepository.findByMemeIdOrderByRecordedAtDesc(eq(id), any())).thenReturn(List.of());

        service.recordReactions(id, new MemeReactionRequest(0L, 3L, 4L));

        ArgumentCaptor<Object> captor = ArgumentCaptor.forClass(Object.class);
        verify(applicationEventPublisher).publishEvent(captor.capture());
        MemeReacted event = (MemeReacted) captor.getValue();
        assertThat(event.ticker()).isEqualTo("STONKS");
        assertThat(event.views()).isZero();
        assertThat(event.likes()).isEqualTo(3L);
        assertThat(event.reposts()).isEqualTo(4L);
    }

    @Test
    void ingestMemeRejectsNearDuplicatePhashWithinHammingThreshold() {
        IngestedMemeDto dto = new IngestedMemeDto(
            "ext-1",
            MemeSource.TELEGRAM_MEMACHH,
            "Test meme",
            "desc",
            "000000000000000f",
            "image/webp",
            100L,
            "dGVzdA==",
            java.util.Set.of()
        );
        when(memeRepository.existsBySourceAndSourceChannelAndExternalId(
            MemeSource.TELEGRAM_MEMACHH, MemeSource.TELEGRAM_MEMACHH.getChannelUsername(), "ext-1"))
            .thenReturn(false);
        when(memeRepository.existsByPhash("000000000000000f")).thenReturn(false);
        when(memeRepository.findAllPhashes()).thenReturn(List.of("0000000000000000"));

        assertThatThrownBy(() -> service.ingestMeme(dto))
            .isInstanceOf(DuplicateMemeException.class)
            .hasMessageContaining("distance=4");
    }

    @Test
    void createMemeRejectsNearDuplicatePhashWithinHammingThreshold() {
        CreateMemeRequest request = new CreateMemeRequest(
            "MANUAL1",
            "Manual meme",
            "desc",
            "manual.webp",
            "image/webp",
            100L,
            java.util.Set.of(),
            null,
            "0x000000000000000F"
        );
        when(memeRepository.findByTicker("MANUAL1")).thenReturn(Optional.empty());
        when(memeRepository.existsByPhash("000000000000000f")).thenReturn(false);
        when(memeRepository.findAllPhashes()).thenReturn(List.of("0000000000000000"));

        assertThatThrownBy(() -> service.createMeme(request))
            .isInstanceOf(DuplicateMemeException.class)
            .hasMessageContaining("distance=4");
    }

    @Test
    void recordReactionsRejectsArchivedMeme() {
        UUID id = UUID.randomUUID();
        Meme meme = Meme.builder()
            .ticker("BANNED")
            .title("Banned meme")
            .imagePath("banned.png")
            .contentType("image/png")
            .source(MemeSource.STARTER)
            .status(MemeStatus.ARCHIVED)
            .build();

        when(memeRepository.findWithTagsById(id)).thenReturn(Optional.of(meme));

        assertThatThrownBy(() -> service.recordReactions(id, new MemeReactionRequest(1L, 1L, 0L)))
            .isInstanceOf(MemeDelistedException.class);
    }

    @Test
    void createMemeRejectsDisallowedContentTypeEvenWithoutBase64() {
        CreateMemeRequest request = new CreateMemeRequest(
            "XSS1",
            "XSS meme",
            "desc",
            "evil.svg",
            "image/svg+xml",
            100L,
            java.util.Set.of(),
            null,
            null
        );
        when(memeRepository.findByTicker("XSS1")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.createMeme(request))
            .isInstanceOf(MemeStorageException.class)
            .hasMessageContaining("Unsupported image content type");
    }
}