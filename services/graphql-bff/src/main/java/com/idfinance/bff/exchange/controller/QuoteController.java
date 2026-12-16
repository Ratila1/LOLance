package com.idfinance.bff.exchange.controller;

import com.idfinance.bff.exchange.dto.quote.QuoteDto;
import com.idfinance.bff.exchange.service.QuoteService;
import lombok.RequiredArgsConstructor;
import org.springframework.graphql.data.method.annotation.QueryMapping;
import org.springframework.stereotype.Controller;

import java.util.List;

@Controller
@RequiredArgsConstructor
public class QuoteController {

    private final QuoteService quoteService;

    @QueryMapping
    public List<QuoteDto> quotes() {
        return quoteService.getQuotes();
    }
}