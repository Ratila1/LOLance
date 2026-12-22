package com.idfinance.bff.meme.service;

import com.idfinance.bff.core.domain.ForecastDirection;
import com.idfinance.bff.core.domain.ReactionType;
import com.idfinance.bff.core.domain.TrendPhase;
import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.meme.dto.meme.MemeAnalyticsDto;
import com.idfinance.bff.meme.dto.meme.MemeReactionRequest;
import com.idfinance.bff.meme.dto.meme.SpecReactionRequest;
import com.idfinance.bff.meme.client.MemeReactionClient;
import com.idfinance.bff.meme.service.impl.DefaultMemeReactionService;
import com.idfinance.bff.meme.validator.MemeRequestValidator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.ResponseEntity;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DefaultMemeReactionServiceTest {

    private static final AuthContext AUTH = new AuthContext("Bearer user-token", "user-api-key");

    @Mock
    private MemeReactionClient memeReactionClient;

    private DefaultMemeReactionService service;

    @BeforeEach
    void setUp() {
        service = new DefaultMemeReactionService(memeReactionClient, new MemeRequestValidator());
    }

    @Test
    void publishReactionReturnsTrueOnAccepted() {
        SpecReactionRequest request = new SpecReactionRequest(ReactionType.LIKE, 5, "web");
        when(memeReactionClient.publishReaction("Bearer user-token", "user-api-key", "internal-token", "STONKS", request))
                .thenReturn(ResponseEntity.accepted().build());

        assertThat(service.publishReaction(AUTH, "internal-token", "STONKS", request)).isTrue();
        verify(memeReactionClient).publishReaction(
                "Bearer user-token", "user-api-key", "internal-token", "STONKS", request);
    }

    @Test
    void recordReactionsRejectsNegativeCounts() {
        UUID id = UUID.randomUUID();

        assertThatThrownBy(() -> service.recordReactions(
                AUTH, "internal-token", id, new MemeReactionRequest(-1, 0, 0)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("reaction");
        verifyNoInteractions(memeReactionClient);
    }

    @Test
    void recordReactionsDelegatesToClient() {
        UUID id = UUID.randomUUID();
        MemeReactionRequest request = new MemeReactionRequest(10, 2, 1);
        MemeAnalyticsDto analytics = new MemeAnalyticsDto(
                id, "STONKS", 10, 2, 1, 0L, 12.0,
                TrendPhase.RISING, 20.0, ForecastDirection.UP, List.of());
        when(memeReactionClient.recordReactions(
                "Bearer user-token", "user-api-key", "internal-token", id, request)).thenReturn(analytics);

        assertThat(service.recordReactions(AUTH, "internal-token", id, request)).isSameAs(analytics);
    }

    @Test
    void publishReactionRejectsLongSource() {
        SpecReactionRequest request = new SpecReactionRequest(
                ReactionType.LIKE, 5, "x".repeat(256));

        assertThatThrownBy(() -> service.publishReaction(AUTH, "internal-token", "STONKS", request))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("source");
        verifyNoInteractions(memeReactionClient);
    }
}
