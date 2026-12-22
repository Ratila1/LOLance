package com.idfinance.bff.market_data.client;

import com.idfinance.bff.market_data.dto.quote.MarketQuoteDto;
import com.idfinance.bff.market_data.dto.candle.CandleDto;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;

import java.util.List;

@HttpExchange
public interface MarketQuoteClient {

    @GetExchange("/api/quotes")
    List<MarketQuoteDto> getQuotes(
            @RequestHeader(value = "Authorization", required = false) String bearerToken,
            @RequestHeader(value = "X-API-Key", required = false) String apiKey
    );

    @GetExchange("/api/quotes/{ticker}/series")
    List<CandleDto> getQuoteSeries(
            @RequestHeader(value = "Authorization", required = false) String bearerToken,
            @RequestHeader(value = "X-API-Key", required = false) String apiKey,
            @PathVariable("ticker") String ticker,
            @RequestParam(value = "interval", defaultValue = "1m") String interval,
            @RequestParam(value = "limit", defaultValue = "60") int limit
    );
}
