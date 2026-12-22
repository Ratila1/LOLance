package com.idfinance.bff.meme.service;

import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.meme.dto.meme.MemeDetailDto;
import com.idfinance.bff.meme.dto.meme.ViralitySnapshotDto;
import com.idfinance.bff.meme.client.MemeAnalyticsClient;
import com.idfinance.bff.meme.service.impl.DefaultMemeAnalyticsService;
import com.idfinance.bff.meme.validator.MemeRequestValidator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DefaultMemeAnalyticsServiceTest {

    private static final AuthContext AUTH = new AuthContext("Bearer token", "api-key");

    @Mock
    private MemeAnalyticsClient memeAnalyticsClient;

    private DefaultMemeAnalyticsService service;

    @BeforeEach
    void setUp() {
        service = new DefaultMemeAnalyticsService(memeAnalyticsClient, new MemeRequestValidator());
    }

    @Test
    void getMemeDetailDelegatesToClient() {
        UUID id = UUID.randomUUID();
        MemeDetailDto detail = new MemeDetailDto(null, List.of());
        when(memeAnalyticsClient.getMemeDetail("Bearer token", "api-key", id, 20)).thenReturn(detail);

        assertThat(service.getMemeDetail(AUTH, id, 20)).isSameAs(detail);
        verify(memeAnalyticsClient).getMemeDetail("Bearer token", "api-key", id, 20);
    }

    @Test
    void getMemeAnalyticsRejectsInvalidHistoryLimit() {
        UUID id = UUID.randomUUID();

        assertThatThrownBy(() -> service.getMemeAnalytics(AUTH, id, 201))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("historyLimit");
        verifyNoInteractions(memeAnalyticsClient);
    }

    @Test
    void getViralityHistoryDelegatesToClient() {
        UUID id = UUID.randomUUID();
        List<ViralitySnapshotDto> history = List.of();
        when(memeAnalyticsClient.getViralityHistory("Bearer token", "api-key", id, 50)).thenReturn(history);

        assertThat(service.getViralityHistory(AUTH, id, 50)).isSameAs(history);
        verify(memeAnalyticsClient).getViralityHistory("Bearer token", "api-key", id, 50);
    }
}
