package com.idfinance.bff.exchange.service.impl;

import com.idfinance.bff.exchange.client.QuoteClient;
import com.idfinance.bff.exchange.dto.quote.QuoteDto;
import com.idfinance.bff.exchange.service.QuoteService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
@RequiredArgsConstructor
public class DefaultQuoteService implements QuoteService {

    private final QuoteClient quoteClient;

    @Override
    public List<QuoteDto> getQuotes() {
        return quoteClient.getQuotes();
    }
}
