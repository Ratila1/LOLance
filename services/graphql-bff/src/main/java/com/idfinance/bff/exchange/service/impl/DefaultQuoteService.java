package com.idfinance.bff.exchange.service.impl;

import com.idfinance.bff.exchange.client.ExchangeClient;
import com.idfinance.bff.exchange.dto.quote.QuoteDto;
import com.idfinance.bff.exchange.service.QuoteService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
@RequiredArgsConstructor
public class DefaultQuoteService implements QuoteService {

    private final ExchangeClient exchangeClient;

    @Override
    public List<QuoteDto> getQuotes() {
        return exchangeClient.getQuotes();
    }
}