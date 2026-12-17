package com.idfinance.bff.market_data.service;

import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.market_data.dto.quote.MarketQuoteDto;

import java.util.List;

public interface MarketQuoteService {
    List<MarketQuoteDto> getQuotes(AuthContext auth);
}
