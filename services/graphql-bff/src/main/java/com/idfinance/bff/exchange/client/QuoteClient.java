package com.idfinance.bff.exchange.client;

import com.idfinance.bff.exchange.dto.quote.QuoteDto;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;

import java.util.List;

@HttpExchange
public interface QuoteClient {

    @GetExchange("/api/quotes")
    List<QuoteDto> getQuotes();
}