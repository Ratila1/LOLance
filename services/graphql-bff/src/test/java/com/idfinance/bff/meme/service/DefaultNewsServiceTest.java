package com.idfinance.bff.meme.service;

import com.idfinance.bff.core.exception.ExchangeApiException;
import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.meme.dto.news.NewsDto;
import com.idfinance.bff.meme.dto.page.PageDto;
import com.idfinance.bff.meme.client.NewsClient;
import com.idfinance.bff.meme.service.impl.DefaultNewsService;
import com.idfinance.bff.meme.validator.MemeRequestValidator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DefaultNewsServiceTest {

    private static final AuthContext AUTH = new AuthContext("Bearer token", "api-key");

    @Mock
    private NewsClient newsClient;

    private DefaultNewsService service;

    @BeforeEach
    void setUp() {
        service = new DefaultNewsService(newsClient, new MemeRequestValidator());
    }

    @Test
    void getNewsDelegatesToClient() {
        PageDto<NewsDto> page = new PageDto<>(List.of(), 0, 0, 0, 20);
        when(newsClient.getNews("Bearer token", "api-key", "STONKS", 0, 20)).thenReturn(page);

        assertThat(service.getNews(AUTH, "STONKS", 0, 20)).isSameAs(page);
        verify(newsClient).getNews("Bearer token", "api-key", "STONKS", 0, 20);
    }

    @Test
    void getNewsValidatesPagination() {
        assertThatThrownBy(() -> service.getNews(AUTH, null, -1, 20))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("page");
        verifyNoInteractions(newsClient);
    }

    @Test
    void getNewsRejectsBlankTicker() {
        assertThatThrownBy(() -> service.getNews(AUTH, "   ", 0, 20))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("ticker");
        verifyNoInteractions(newsClient);
    }

    @Test
    void getNewsTrimsTicker() {
        PageDto<NewsDto> page = new PageDto<>(List.of(), 0, 0, 0, 20);
        when(newsClient.getNews("Bearer token", "api-key", "STONKS", 0, 20)).thenReturn(page);

        assertThat(service.getNews(AUTH, " STONKS ", 0, 20)).isSameAs(page);
        verify(newsClient).getNews("Bearer token", "api-key", "STONKS", 0, 20);
    }

    @Test
    void syncNewsExtractsCountAndHandlesMissingMap() {
        when(newsClient.syncNews("Bearer token", "api-key", "token")).thenReturn(Map.of("synced", 7));

        assertThat(service.syncNews(AUTH, "token")).isEqualTo(7);

        when(newsClient.syncNews("Bearer token", "api-key", "other")).thenReturn(null);
        assertThat(service.syncNews(AUTH, "other")).isZero();
    }

    @Test
    void syncNewsRejectsMissingOrBlankAdminToken() {
        assertThatThrownBy(() -> service.syncNews(AUTH, null))
                .isInstanceOfSatisfying(ExchangeApiException.class,
                        ex -> assertThat(ex.getStatus()).isEqualTo(401));
        assertThatThrownBy(() -> service.syncNews(AUTH, "   "))
                .isInstanceOfSatisfying(ExchangeApiException.class,
                        ex -> assertThat(ex.getStatus()).isEqualTo(401));
        verifyNoInteractions(newsClient);
    }

    @Test
    void syncNewsPropagatesAuthErrorFromClient() {
        when(newsClient.syncNews("Bearer token", "api-key", "invalid"))
                .thenThrow(new ExchangeApiException(401, "UNAUTHORIZED", "Invalid admin token",
                        null, null, null));

        assertThatThrownBy(() -> service.syncNews(AUTH, "invalid"))
                .isInstanceOfSatisfying(ExchangeApiException.class,
                        ex -> assertThat(ex.getStatus()).isEqualTo(401));
    }
}
