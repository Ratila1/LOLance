package com.idfinance.bff.market_data.client;

import com.idfinance.bff.market_data.dto.quote.MarketQuoteDto;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;

import java.util.List;

@HttpExchange
public interface MarketQuoteClient {

    @GetExchange("/api/quotes")
    List<MarketQuoteDto> getQuotes(
            @RequestHeader(value = "X-API-Key", required = false) String apiKey
    );
}
