package com.idfinance.bff.market_data.service;

import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.market_data.client.MoversClient;
import com.idfinance.bff.market_data.dto.movers.MoverDto;
import com.idfinance.bff.market_data.dto.movers.MoversDto;
import com.idfinance.bff.market_data.service.impl.DefaultMoversService;
import com.idfinance.bff.market_data.validator.MarketDataRequestValidator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DefaultMoversServiceTest {

    private static final AuthContext AUTH = new AuthContext("Bearer token", "api-key");

    @Mock
    private MoversClient moversClient;

    private DefaultMoversService service;

    @BeforeEach
    void setUp() {
        service = new DefaultMoversService(moversClient, new MarketDataRequestValidator());
    }

    @Test
    void getTopMoversDelegatesWithApiKey() {
        MoversDto movers = new MoversDto("15m", List.of(
                new MoverDto("PEPE", 5.0, 12345L, 10.5, 2.0, "VIRAL")));
        when(moversClient.getTopMovers("Bearer token", "api-key", "15m", "hype", 10, 2))
                .thenReturn(movers);

        assertThat(service.getTopMovers(AUTH, "15m", "hype", 10, 2)).isSameAs(movers);
        verify(moversClient).getTopMovers("Bearer token", "api-key", "15m", "hype", 10, 2);
    }

    @Test
    void getTopMoversRejectsInvalidArgumentsWithoutCallingClient() {
        assertThatThrownBy(() -> service.getTopMovers(AUTH, "2s", "price", 10, 0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("window");
        assertThatThrownBy(() -> service.getTopMovers(AUTH, "15m", "volume", 10, 0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("by");
        assertThatThrownBy(() -> service.getTopMovers(AUTH, "15m", "price", 0, 0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("limit");
        assertThatThrownBy(() -> service.getTopMovers(AUTH, "15m", "price", 101, 0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("limit");
        assertThatThrownBy(() -> service.getTopMovers(AUTH, "15m", "price", 10, -1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("offset");

        verifyNoInteractions(moversClient);
    }
}
