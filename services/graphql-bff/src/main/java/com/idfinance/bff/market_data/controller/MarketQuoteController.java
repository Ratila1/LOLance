package com.idfinance.bff.market_data.controller;

import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.market_data.dto.quote.MarketQuoteDto;
import com.idfinance.bff.market_data.service.MarketQuoteService;
import lombok.RequiredArgsConstructor;
import org.springframework.graphql.data.method.annotation.ContextValue;
import org.springframework.graphql.data.method.annotation.QueryMapping;
import org.springframework.stereotype.Controller;

import java.util.List;

import static com.idfinance.bff.core.util.AuthUtil.safeAuth;

@Controller
@RequiredArgsConstructor
public class MarketQuoteController {

    private final MarketQuoteService marketQuoteService;

    @QueryMapping
    public List<MarketQuoteDto> marketQuotes(
            @ContextValue(name = "authContext", required = false) AuthContext auth
    ) {
        return marketQuoteService.getQuotes(safeAuth(auth));
    }
}
