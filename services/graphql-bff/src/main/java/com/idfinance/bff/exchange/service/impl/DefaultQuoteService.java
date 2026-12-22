package com.idfinance.bff.exchange.service.impl;

import com.idfinance.bff.exchange.client.QuoteClient;
import com.idfinance.bff.exchange.dto.quote.QuoteDto;
import com.idfinance.bff.exchange.service.QuoteService;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
@RequiredArgsConstructor
public class DefaultQuoteService implements QuoteService {

    private final QuoteClient quoteClient;

    @Override
    @CircuitBreaker(name = "exchange-service")
    @Retry(name = "exchange-service")
    public List<QuoteDto> getQuotes() {
        return quoteClient.getQuotes();
    }
}
