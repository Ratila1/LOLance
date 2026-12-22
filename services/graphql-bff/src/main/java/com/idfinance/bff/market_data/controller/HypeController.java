package com.idfinance.bff.market_data.controller;

import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.exchange.dto.position.PositionDto;
import com.idfinance.bff.market_data.dto.hype.HypeBatchDto;
import com.idfinance.bff.market_data.dto.hype.HypeDto;
import com.idfinance.bff.market_data.dto.hype.HypeKey;
import com.idfinance.bff.market_data.dto.hype.HypeSeriesDto;
import com.idfinance.bff.market_data.service.HypeService;
import lombok.RequiredArgsConstructor;
import org.dataloader.DataLoader;
import org.springframework.graphql.data.method.annotation.Argument;
import org.springframework.graphql.data.method.annotation.ContextValue;
import org.springframework.graphql.data.method.annotation.QueryMapping;
import org.springframework.graphql.data.method.annotation.SchemaMapping;
import org.springframework.stereotype.Controller;

import java.util.List;
import java.util.concurrent.CompletableFuture;

import static com.idfinance.bff.core.util.AuthUtil.safeAuth;

@Controller
@RequiredArgsConstructor
public class HypeController {

    private final HypeService hypeService;

    @QueryMapping
    public HypeDto marketHype(
            @ContextValue(name = "authContext", required = false) AuthContext auth,
            @Argument String ticker,
            @Argument String window
    ) {
        return hypeService.getHype(safeAuth(auth), ticker, window);
    }

    @QueryMapping
    public HypeBatchDto marketHypeBatch(
            @ContextValue(name = "authContext", required = false) AuthContext auth,
            @Argument List<String> tickers,
            @Argument String window
    ) {
        return hypeService.getHypeBatch(safeAuth(auth), tickers, window);
    }

    @QueryMapping
    public HypeSeriesDto marketHypeSeries(
            @ContextValue(name = "authContext", required = false) AuthContext auth,
            @Argument String ticker,
            @Argument String window,
            @Argument String step
    ) {
        return hypeService.getHypeSeries(safeAuth(auth), ticker, window, step);
    }

    @SchemaMapping(typeName = "Position", field = "hype")
    public CompletableFuture<HypeDto> positionHype(
            PositionDto position,
            @Argument String window,
            DataLoader<HypeKey, HypeDto> hypeLoader
    ) {
        String effectiveWindow = window != null ? window : "15m";
        return hypeLoader.load(new HypeKey(effectiveWindow, position.ticker()));
    }
}
