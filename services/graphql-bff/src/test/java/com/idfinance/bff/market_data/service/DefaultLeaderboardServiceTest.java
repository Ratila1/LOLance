package com.idfinance.bff.market_data.service;

import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.market_data.client.LeaderboardClient;
import com.idfinance.bff.market_data.dto.leaderboard.LeaderboardDto;
import com.idfinance.bff.market_data.dto.leaderboard.LeaderboardEntryDto;
import com.idfinance.bff.market_data.service.impl.DefaultLeaderboardService;
import com.idfinance.bff.market_data.validator.MarketDataRequestValidator;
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
class DefaultLeaderboardServiceTest {

    private static final AuthContext AUTH = new AuthContext("Bearer token", "api-key");

    @Mock
    private LeaderboardClient leaderboardClient;

    private DefaultLeaderboardService service;

    @BeforeEach
    void setUp() {
        service = new DefaultLeaderboardService(leaderboardClient, new MarketDataRequestValidator());
    }

    @Test
    void getLeaderboardDelegatesWithApiKey() {
        LeaderboardDto leaderboard = new LeaderboardDto("2026-01-01T00:00:00Z", List.of(
                new LeaderboardEntryDto(1, UUID.fromString("11111111-1111-1111-1111-111111111111"),
                        "Alice", 1000000, 500000, 500000)));
        when(leaderboardClient.getLeaderboard("Bearer token", "api-key", 50)).thenReturn(leaderboard);

        assertThat(service.getLeaderboard(AUTH, 50)).isSameAs(leaderboard);
        verify(leaderboardClient).getLeaderboard("Bearer token", "api-key", 50);
    }

    @Test
    void getLeaderboardRejectsInvalidLimitWithoutCallingClient() {
        assertThatThrownBy(() -> service.getLeaderboard(AUTH, 0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("limit");
        assertThatThrownBy(() -> service.getLeaderboard(AUTH, 101))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("limit");

        verifyNoInteractions(leaderboardClient);
    }
}
