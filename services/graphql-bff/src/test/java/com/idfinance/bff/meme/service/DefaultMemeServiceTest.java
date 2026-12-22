package com.idfinance.bff.meme.service;

import com.idfinance.bff.core.exception.ExchangeApiException;
import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.meme.dto.meme.CreateMemeRequest;
import com.idfinance.bff.meme.dto.meme.MemeDto;
import com.idfinance.bff.meme.dto.page.PageDto;
import com.idfinance.bff.meme.client.MemeClient;
import com.idfinance.bff.meme.service.impl.DefaultMemeService;
import com.idfinance.bff.meme.validator.MemeRequestValidator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.ResponseEntity;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DefaultMemeServiceTest {

    @Mock
    private MemeClient memeClient;

    private DefaultMemeService service;

    @BeforeEach
    void setUp() {
        service = new DefaultMemeService(memeClient, new MemeRequestValidator());
    }

    @Test
    void getMemesDelegatesToClient() {
        PageDto<MemeDto> page = new PageDto<>(List.of(), 0, 0, 1, 10);
        when(memeClient.getMemes(Set.of("funny"), 1, 10, "viralityScore,desc")).thenReturn(page);

        PageDto<MemeDto> result = service.getMemes(Set.of("funny"), 1, 10, "viralityScore,desc");

        assertThat(result).isSameAs(page);
        verify(memeClient).getMemes(Set.of("funny"), 1, 10, "viralityScore,desc");
    }

    @Test
    void getMemesRejectsBlankTag() {
        assertThatThrownBy(() -> service.getMemes(Set.of(" "), 0, 20, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("tag");
        verifyNoInteractions(memeClient);
    }

    @Test
    void searchMemesRejectsMalformedDateRange() {
        assertThatThrownBy(() -> service.searchMemes("q", null, "not-a-date", null, 0, 20, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("from");
        verifyNoInteractions(memeClient);
    }

    @Test
    void searchMemesRejectsBlankTag() {
        assertThatThrownBy(() -> service.searchMemes("q", Set.of(" "), null, null, 0, 20, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("tag");
        verifyNoInteractions(memeClient);
    }

    @Test
    void getMemesBatchJoinsTickers() {
        List<MemeDto> memes = List.of();
        when(memeClient.getMemesBatch("STONKS,DOGE")).thenReturn(memes);

        assertThat(service.getMemesBatch(List.of("STONKS", "DOGE"))).isSameAs(memes);
        verify(memeClient).getMemesBatch("STONKS,DOGE");
    }

    @Test
    void getMemesBatchTrimsAndDeduplicatesTickers() {
        List<MemeDto> memes = List.of();
        when(memeClient.getMemesBatch("STONKS,DOGE")).thenReturn(memes);

        assertThat(service.getMemesBatch(List.of(" STONKS ", "DOGE", "STONKS"))).isSameAs(memes);
        verify(memeClient).getMemesBatch("STONKS,DOGE");
    }

    @Test
    void getMemesBatchRejectsTooManyTickers() {
        List<String> tickers = java.util.stream.IntStream.range(0, 101)
                .mapToObj(index -> "T" + index)
                .toList();

        assertThatThrownBy(() -> service.getMemesBatch(tickers))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("100");
        verifyNoInteractions(memeClient);
    }

    @Test
    void getMemesBatchRejectsNullTickerElement() {
        assertThatThrownBy(() -> service.getMemesBatch(java.util.Arrays.asList("STONKS", null)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("ticker");
        verifyNoInteractions(memeClient);
    }

    @Test
    void archiveMemeReturnsTrue() {
        UUID id = UUID.randomUUID();
        AuthContext auth = new AuthContext("Bearer user-token", "user-api-key");
        when(memeClient.archiveMeme("admin-token", "internal-token", "Bearer user-token", "user-api-key", id))
                .thenReturn(ResponseEntity.noContent().build());

        assertThat(service.archiveMeme("admin-token", "internal-token", auth, id)).isTrue();
        verify(memeClient).archiveMeme("admin-token", "internal-token", "Bearer user-token", "user-api-key", id);
    }

    @Test
    void syncStarterMemesExtractsCount() {
        when(memeClient.syncStarterMemes("token")).thenReturn(Map.of("imported", 3));

        assertThat(service.syncStarterMemes("token")).isEqualTo(3);
    }

    @Test
    void syncStarterMemesRejectsMissingOrBlankAdminToken() {
        assertThatThrownBy(() -> service.syncStarterMemes(null))
                .isInstanceOfSatisfying(ExchangeApiException.class,
                        ex -> assertThat(ex.getStatus()).isEqualTo(401));
        assertThatThrownBy(() -> service.syncStarterMemes("   "))
                .isInstanceOfSatisfying(ExchangeApiException.class,
                        ex -> assertThat(ex.getStatus()).isEqualTo(401));
        verifyNoInteractions(memeClient);
    }

    @Test
    void delistMemeRejectsMissingAdminToken() {
        assertThatThrownBy(() -> service.delistMeme(" ", "STONKS"))
                .isInstanceOfSatisfying(ExchangeApiException.class,
                        ex -> assertThat(ex.getStatus()).isEqualTo(401));
        verifyNoInteractions(memeClient);
    }

    @Test
    void createMemeRejectsBlankTicker() {
        CreateMemeRequest request = new CreateMemeRequest(" ", "Title", null, "img/path", "image/png", null, null);

        assertThatThrownBy(() -> service.createMeme(null, null, new AuthContext(null, null), request))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("ticker");
        verifyNoInteractions(memeClient);
    }

    @Test
    void createMemeForwardsCredentials() {
        CreateMemeRequest request = new CreateMemeRequest(
                "STONKS", "Title", null, "img/path", "image/png", 0L, null);
        MemeDto created = new MemeDto(
                UUID.randomUUID(), "STONKS", "Title", null, null, null, null, null, null,
                0, null, null, 0, 64, 1, 1L, 0, null, null, null, null);
        AuthContext auth = new AuthContext("Bearer user-token", "user-api-key");
        when(memeClient.createMeme("admin-token", "internal-token", "Bearer user-token", "user-api-key", request))
                .thenReturn(created);

        assertThat(service.createMeme("admin-token", "internal-token", auth, request)).isSameAs(created);
    }
}
