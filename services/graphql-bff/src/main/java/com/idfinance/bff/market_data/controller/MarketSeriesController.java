package com.idfinance.bff.market_data.controller;

import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.market_data.dto.candle.MarketSeriesDto;
import com.idfinance.bff.market_data.service.MarketSeriesService;
import lombok.RequiredArgsConstructor;
import org.springframework.graphql.data.method.annotation.Argument;
import org.springframework.graphql.data.method.annotation.ContextValue;
import org.springframework.graphql.data.method.annotation.QueryMapping;
import org.springframework.stereotype.Controller;

import java.util.List;

import static com.idfinance.bff.core.util.AuthUtil.safeAuth;

@Controller
@RequiredArgsConstructor
public class MarketSeriesController {

    private final MarketSeriesService marketSeriesService;

    @QueryMapping
    public MarketSeriesDto marketSeries(
            @ContextValue(name = "authContext", required = false) AuthContext auth,
            @Argument String ticker,
            @Argument String interval,
            @Argument int limit
    ) {
        return marketSeriesService.getSeries(safeAuth(auth), ticker, interval, limit);
    }

    @QueryMapping
    public List<MarketSeriesDto> marketSeriesBatch(
            @ContextValue(name = "authContext", required = false) AuthContext auth,
            @Argument List<String> tickers,
            @Argument String interval,
            @Argument int limit
    ) {
        return marketSeriesService.getSeriesBatch(safeAuth(auth), tickers, interval, limit);
    }
}
