package com.idfinance.bff.exchange.service;

import com.idfinance.bff.exchange.dto.quote.QuoteDto;

import java.util.List;

public interface QuoteService {

    List<QuoteDto> getQuotes();
}