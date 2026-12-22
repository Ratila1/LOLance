package com.idfinance.bff.market_data.service;

import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.market_data.client.CandleClient;
import com.idfinance.bff.market_data.dto.candle.CandleDto;
import com.idfinance.bff.market_data.service.impl.DefaultCandleService;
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
class DefaultCandleServiceTest {

    private static final AuthContext AUTH = new AuthContext("Bearer token", "api-key");

    @Mock
    private CandleClient candleClient;

    private DefaultCandleService service;

    @BeforeEach
    void setUp() {
        service = new DefaultCandleService(candleClient, new MarketDataRequestValidator());
    }

    @Test
    void getCandlesDelegatesWithApiKey() {
        List<CandleDto> candles = List.of(new CandleDto(
                "PEPE", "5m", "2026-01-01T00:00:00Z", 100, 120, 90, 110, 50, 5));
        when(candleClient.getCandles(
                "Bearer token", "api-key", "PEPE", "5m",
                "2026-01-01T00:00:00Z", "2026-01-01T01:00:00Z", 250))
                .thenReturn(candles);

        assertThat(service.getCandles(
                AUTH, "PEPE", "5m", "2026-01-01T00:00:00Z", "2026-01-01T01:00:00Z", 250))
                .isSameAs(candles);
        verify(candleClient).getCandles(
                "Bearer token", "api-key", "PEPE", "5m",
                "2026-01-01T00:00:00Z", "2026-01-01T01:00:00Z", 250);
    }

    @Test
    void getCandlesRejectsInvalidArgumentsWithoutCallingClient() {
        assertThatThrownBy(() -> service.getCandles(AUTH, "bad!", "1m", null, null, 100))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("ticker");
        assertThatThrownBy(() -> service.getCandles(AUTH, "PEPE", "2m", null, null, 100))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("interval");
        assertThatThrownBy(() -> service.getCandles(AUTH, "PEPE", "1m", null, null, 0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("limit");
        assertThatThrownBy(() -> service.getCandles(AUTH, "PEPE", "1m", null, null, 1001))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("limit");
        assertThatThrownBy(() -> service.getCandles(AUTH, "PEPE", "1m", "not-a-date", null, 100))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("from");
        assertThatThrownBy(() -> service.getCandles(AUTH, "PEPE", "1m", null, " ", 100))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("to");
        assertThatThrownBy(() -> service.getCandles(
                AUTH, "PEPE", "1m", "2026-01-02T00:00:00Z", "2026-01-01T00:00:00Z", 100))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("before");
        assertThatThrownBy(() -> service.getCandles(
                AUTH, "PEPE", "1m", "2026-01-01T00:00:00Z", "2026-01-01T00:00:00Z", 100))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("before");

        verifyNoInteractions(candleClient);
    }
}
