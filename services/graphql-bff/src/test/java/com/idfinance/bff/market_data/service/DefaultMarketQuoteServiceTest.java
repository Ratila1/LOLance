package com.idfinance.bff.market_data.service;

import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.market_data.client.MarketQuoteClient;
import com.idfinance.bff.market_data.dto.quote.MarketQuoteDto;
import com.idfinance.bff.market_data.service.impl.DefaultMarketQuoteService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DefaultMarketQuoteServiceTest {

    private static final AuthContext AUTH = new AuthContext("Bearer token", "api-key");

    @Mock
    private MarketQuoteClient marketQuoteClient;

    private DefaultMarketQuoteService service;

    @BeforeEach
    void setUp() {
        service = new DefaultMarketQuoteService(marketQuoteClient);
    }

    @Test
    void getQuotesDelegatesWithApiKey() {
        List<MarketQuoteDto> quotes = List.of(
                new MarketQuoteDto("PEPE", 12345L, 1.5, -2.25, 1000L, "2026-01-01T00:00:00Z"));
        when(marketQuoteClient.getQuotes("api-key")).thenReturn(quotes);

        assertThat(service.getQuotes(AUTH)).isSameAs(quotes);
        verify(marketQuoteClient).getQuotes("api-key");
    }

    @Test
    void getQuotesForwardsNullApiKey() {
        List<MarketQuoteDto> quotes = List.of();
        when(marketQuoteClient.getQuotes(null)).thenReturn(quotes);

        assertThat(service.getQuotes(new AuthContext(null, null))).isSameAs(quotes);
        verify(marketQuoteClient).getQuotes(null);
    }
}
