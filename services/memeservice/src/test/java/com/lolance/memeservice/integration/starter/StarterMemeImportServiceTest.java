package com.lolance.memeservice.integration.starter;

import com.lolance.memeservice.dto.MemeResponse;
import com.lolance.memeservice.event.MemeExchangePublishRequested;
import com.lolance.memeservice.event.MemeListed;
import com.lolance.memeservice.mapper.MemeMapper;
import com.lolance.memeservice.model.Meme;
import com.lolance.memeservice.model.Tag;
import com.lolance.memeservice.model.enums.ForecastDirection;
import com.lolance.memeservice.model.enums.MemeSource;
import com.lolance.memeservice.model.enums.MemeStatus;
import com.lolance.memeservice.model.enums.TrendPhase;
import com.lolance.memeservice.repository.MemeRepository;
import com.lolance.memeservice.repository.MemeViralitySnapshotRepository;
import com.lolance.memeservice.service.MemeStorageService;
import com.lolance.memeservice.service.TagService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class StarterMemeImportServiceTest {

    @Mock
    private MemeRepository memeRepository;
    @Mock
    private MemeViralitySnapshotRepository snapshotRepository;
    @Mock
    private TagService tagService;
    @Mock
    private MemeStorageService storageService;
    @Mock
    private MemeMapper memeMapper;
    @Mock
    private ApplicationEventPublisher eventPublisher;

    private StarterMemeImportService importService;

    @BeforeEach
    void setUp() {
        importService = new StarterMemeImportService(
            memeRepository,
            snapshotRepository,
            tagService,
            storageService,
            memeMapper,
            eventPublisher
        );
    }

    @Test
    void importsNewStarterMemeAndPublishesMemeListed() {
        UUID id = UUID.randomUUID();
        StarterMemeRow row = new StarterMemeRow(
            id,
            "pin-001",
            "Crumbs rage",
            "Desc",
            Set.of("life"),
            "image/webp",
            new byte[]{1, 2, 3},
            "813ef4c88b1675d6",
            MemeSource.PINTEREST
        );

        when(memeRepository.findByTicker("PIN-001")).thenReturn(Optional.empty());
        when(memeRepository.existsByPhash("813ef4c88b1675d6")).thenReturn(false);
        when(storageService.saveBytes(any(), any())).thenReturn(new MemeStorageService.StoredImage("pin.webp", 3L));
        when(tagService.resolveTags(any())).thenReturn(Set.of(new Tag("life"), new Tag("classic")));
        when(memeRepository.save(any(Meme.class))).thenAnswer(inv -> inv.getArgument(0));
        when(memeMapper.toResponse(any(Meme.class))).thenReturn(new MemeResponse(
            id, "PIN-001", "Crumbs rage", "Desc", "http://localhost:8080/img",
            "image/webp", 3L, MemeSource.PINTEREST, null, 10.0, TrendPhase.STABLE, MemeStatus.ACTIVE,
            0, 0, 0, 10.0, ForecastDirection.STABLE, Set.of("life", "classic"), Instant.now(), Instant.now()
        ));

        boolean imported = importService.importIfAbsent(row);

        assertThat(imported).isTrue();
        verify(memeRepository).save(any(Meme.class));
        verify(snapshotRepository).save(any());
        verify(eventPublisher).publishEvent(any(MemeListed.class));
        verify(eventPublisher).publishEvent(any(MemeExchangePublishRequested.class));
    }

    @Test
    void skipsExistingStarterMemeByTicker() {
        StarterMemeRow row = new StarterMemeRow(
            UUID.randomUUID(), "PIN-001", "Title", null, Set.of(), "image/webp",
            new byte[]{1}, "hash", MemeSource.PINTEREST
        );
        when(memeRepository.findByTicker("PIN-001")).thenReturn(Optional.of(
            Meme.builder().ticker("PIN-001").title("Title").imagePath("a.webp")
                .contentType("image/webp").source(MemeSource.PINTEREST).build()
        ));

        boolean imported = importService.importIfAbsent(row);

        assertThat(imported).isFalse();
        verify(storageService, never()).saveBytes(any(), any());
        verify(eventPublisher, never()).publishEvent(any());
    }
}
