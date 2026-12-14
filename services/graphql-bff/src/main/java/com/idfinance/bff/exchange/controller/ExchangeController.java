package com.idfinance.bff.exchange.controller;

import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.exchange.dto.player.PlayerMeDto;
import com.idfinance.bff.exchange.dto.portfolio.PortfolioDto;
import com.idfinance.bff.exchange.dto.quote.QuoteDto;
import com.idfinance.bff.exchange.dto.trade.TradeDto;
import com.idfinance.bff.exchange.service.ExchangeService;
import lombok.RequiredArgsConstructor;
import org.springframework.graphql.data.method.annotation.Argument;
import org.springframework.graphql.data.method.annotation.ContextValue;
import org.springframework.graphql.data.method.annotation.QueryMapping;
import org.springframework.stereotype.Controller;

import java.util.List;

import static com.idfinance.bff.core.util.AuthUtil.safeAuth;

@Controller
@RequiredArgsConstructor
public class ExchangeController {

    private final ExchangeService exchangeService;

    @QueryMapping
    public List<QuoteDto> quotes() {
        return exchangeService.getQuotes();
    }

    @QueryMapping
    public List<TradeDto> trades(
            @ContextValue(name = "authContext", required = false) AuthContext auth,
            @Argument String ticker,
            @Argument boolean mine,
            @Argument int page,
            @Argument int size
    ) {
        return exchangeService.getTrades(safeAuth(auth), ticker, mine, page, size);
    }

    @QueryMapping
    public PortfolioDto portfolio(
            @ContextValue(name = "authContext", required = false) AuthContext auth
    ) {
        return exchangeService.getPortfolio(safeAuth(auth));
    }

    @QueryMapping
    public PlayerMeDto me(
            @ContextValue(name = "authContext", required = false) AuthContext auth
    ) {
        return exchangeService.getMe(safeAuth(auth));
    }
}