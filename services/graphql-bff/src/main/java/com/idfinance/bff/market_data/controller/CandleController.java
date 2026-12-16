package com.idfinance.bff.market_data.controller;

import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.market_data.dto.candle.CandleDto;
import com.idfinance.bff.market_data.service.CandleService;
import lombok.RequiredArgsConstructor;
import org.springframework.graphql.data.method.annotation.Argument;
import org.springframework.graphql.data.method.annotation.ContextValue;
import org.springframework.graphql.data.method.annotation.QueryMapping;
import org.springframework.stereotype.Controller;

import java.util.List;

import static com.idfinance.bff.core.util.AuthUtil.safeAuth;

@Controller
@RequiredArgsConstructor
public class CandleController {

    private final CandleService candleService;

    @QueryMapping
    public List<CandleDto> marketCandles(
            @ContextValue(name = "authContext", required = false) AuthContext auth,
            @Argument String ticker,
            @Argument String interval,
            @Argument String from,
            @Argument String to,
            @Argument int limit
    ) {
        return candleService.getCandles(safeAuth(auth), ticker, interval, from, to, limit);
    }
}
