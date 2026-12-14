package com.idfinance.bff.exchange.service;

import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.exchange.dto.player.PlayerMeDto;
import com.idfinance.bff.exchange.dto.portfolio.PortfolioDto;
import com.idfinance.bff.exchange.dto.quote.QuoteDto;
import com.idfinance.bff.exchange.dto.trade.TradeDto;

import java.util.List;

public interface ExchangeService {

    List<QuoteDto> getQuotes();

    List<TradeDto> getTrades(AuthContext auth, String ticker, boolean mine, int page, int size);

    PortfolioDto getPortfolio(AuthContext auth);

    PlayerMeDto getMe(AuthContext auth);
}
