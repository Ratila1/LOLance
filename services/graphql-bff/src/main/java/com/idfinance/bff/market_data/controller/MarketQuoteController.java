package com.idfinance.bff.market_data.controller;

import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.exchange.dto.instrument.InstrumentDto;
import com.idfinance.bff.exchange.dto.position.PositionDto;
import com.idfinance.bff.market_data.dto.quote.MarketQuoteDto;
import com.idfinance.bff.market_data.service.MarketQuoteService;
import lombok.RequiredArgsConstructor;
import org.dataloader.DataLoader;
import org.springframework.graphql.data.method.annotation.ContextValue;
import org.springframework.graphql.data.method.annotation.QueryMapping;
import org.springframework.graphql.data.method.annotation.SchemaMapping;
import org.springframework.stereotype.Controller;

import java.util.List;
import java.util.concurrent.CompletableFuture;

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

    @SchemaMapping(typeName = "Instrument", field = "marketQuote")
    public CompletableFuture<MarketQuoteDto> instrumentMarketQuote(
            InstrumentDto instrument,
            DataLoader<String, MarketQuoteDto> quoteLoader
    ) {
        return quoteLoader.load(instrument.ticker());
    }

    @SchemaMapping(typeName = "Position", field = "marketQuote")
    public CompletableFuture<MarketQuoteDto> positionMarketQuote(
            PositionDto position,
            DataLoader<String, MarketQuoteDto> quoteLoader
    ) {
        return quoteLoader.load(position.ticker());
    }
}
