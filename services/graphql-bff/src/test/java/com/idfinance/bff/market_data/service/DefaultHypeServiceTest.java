package com.idfinance.bff.market_data.service;

import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.market_data.client.HypeClient;
import com.idfinance.bff.market_data.dto.hype.HypeBatchDto;
import com.idfinance.bff.market_data.dto.hype.HypeDto;
import com.idfinance.bff.market_data.dto.hype.HypePointDto;
import com.idfinance.bff.market_data.dto.hype.HypeSeriesDto;
import com.idfinance.bff.market_data.dto.hype.HypeTotalsDto;
import com.idfinance.bff.market_data.service.impl.DefaultHypeService;
import com.idfinance.bff.market_data.validator.MarketDataRequestValidator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Arrays;
import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DefaultHypeServiceTest {

    private static final AuthContext AUTH = new AuthContext("Bearer token", "api-key");

    @Mock
    private HypeClient hypeClient;

    private DefaultHypeService service;

    @BeforeEach
    void setUp() {
        service = new DefaultHypeService(hypeClient, new MarketDataRequestValidator());
    }

    @Test
    void getHypeDelegatesWithApiKey() {
        HypeDto hype = new HypeDto("PEPE", "15m", 10.5, 3, 1.25, 2.0, "VIRAL",
                new HypeTotalsDto(100, 20, 5), "2026-01-01T00:00:00Z");
        when(hypeClient.getHype("Bearer token", "api-key", "PEPE", "15m")).thenReturn(hype);

        assertThat(service.getHype(AUTH, "PEPE", "15m")).isSameAs(hype);
        verify(hypeClient).getHype("Bearer token", "api-key", "PEPE", "15m");
    }

    @Test
    void getHypeRejectsInvalidTickerOrWindowWithoutCallingClient() {
        assertThatThrownBy(() -> service.getHype(AUTH, "bad!", "15m"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("ticker");
        assertThatThrownBy(() -> service.getHype(AUTH, "PEPE", "2s"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("window");

        verifyNoInteractions(hypeClient);
    }

    @Test
    void getHypeBatchNormalizesAndJoinsTickers() {
        HypeBatchDto batch = new HypeBatchDto(List.of());
        when(hypeClient.getHypeBatch("Bearer token", "api-key", "PEPE,DOGE", "15m")).thenReturn(batch);

        assertThat(service.getHypeBatch(AUTH, List.of(" PEPE ", "DOGE", "PEPE"), "15m"))
                .isSameAs(batch);
        verify(hypeClient).getHypeBatch("Bearer token", "api-key", "PEPE,DOGE", "15m");
    }

    @Test
    void getHypeBatchRejectsInvalidWindowAndTickersWithoutCallingClient() {
        assertThatThrownBy(() -> service.getHypeBatch(AUTH, List.of("PEPE"), "2s"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("window");
        assertThatThrownBy(() -> service.getHypeBatch(AUTH, null, "15m"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("tickers");
        assertThatThrownBy(() -> service.getHypeBatch(AUTH, List.of(), "15m"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("tickers");
        assertThatThrownBy(() -> service.getHypeBatch(AUTH, Arrays.asList("PEPE", null), "15m"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("ticker");
        assertThatThrownBy(() -> service.getHypeBatch(AUTH, List.of("PEPE", " "), "15m"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("ticker");
        assertThatThrownBy(() -> service.getHypeBatch(AUTH, List.of("PEPE", "bad!"), "15m"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("ticker");
        List<String> tooMany = IntStream.range(0, 101).mapToObj(index -> "T" + index).toList();
        assertThatThrownBy(() -> service.getHypeBatch(AUTH, tooMany, "15m"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("100");

        verifyNoInteractions(hypeClient);
    }

    @Test
    void getHypeSeriesDelegatesWithApiKey() {
        HypeSeriesDto series = new HypeSeriesDto("PEPE", "5m",
                List.of(new HypePointDto("2026-01-01T00:00:00Z", 12.5)));
        when(hypeClient.getHypeSeries("Bearer token", "api-key", "PEPE", "1h", "5m"))
                .thenReturn(series);

        assertThat(service.getHypeSeries(AUTH, "PEPE", "1h", "5m")).isSameAs(series);
        verify(hypeClient).getHypeSeries("Bearer token", "api-key", "PEPE", "1h", "5m");
    }

    @Test
    void getHypeSeriesRejectsInvalidArgumentsWithoutCallingClient() {
        assertThatThrownBy(() -> service.getHypeSeries(AUTH, "bad!", "1h", "1m"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("ticker");
        assertThatThrownBy(() -> service.getHypeSeries(AUTH, "PEPE", "2s", "1m"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("window");
        assertThatThrownBy(() -> service.getHypeSeries(AUTH, "PEPE", "1h", "2m"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("step");
        assertThatThrownBy(() -> service.getHypeSeries(AUTH, "PEPE", "15m", "1h"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("step");

        verifyNoInteractions(hypeClient);
    }
}
