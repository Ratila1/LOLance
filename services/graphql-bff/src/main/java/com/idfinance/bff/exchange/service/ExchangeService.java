package com.idfinance.bff.exchange.service;

import com.idfinance.bff.exchange.dto.auth.ApiKeyResponse;
import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.exchange.dto.instrument.CreateInstrumentRequest;
import com.idfinance.bff.exchange.dto.instrument.InstrumentDto;
import com.idfinance.bff.exchange.dto.player.CreatePlayerRequest;
import com.idfinance.bff.exchange.dto.player.PlayerMeDto;
import com.idfinance.bff.exchange.dto.portfolio.PortfolioDto;
import com.idfinance.bff.exchange.dto.portfolio.PortfolioReconcileEntryDto;
import com.idfinance.bff.exchange.dto.quote.QuoteDto;
import com.idfinance.bff.exchange.dto.trade.TradeDto;

import java.util.List;
import java.util.UUID;

public interface ExchangeService {

    List<QuoteDto> getQuotes();

    List<TradeDto> getTrades(AuthContext auth, String ticker, boolean mine, int page, int size);

    PortfolioDto getPortfolio(AuthContext auth);

    PlayerMeDto getMe(AuthContext auth);

    ApiKeyResponse createPlayer(String adminToken, CreatePlayerRequest request);

    ApiKeyResponse rotatePlayerApiKey(String adminToken, UUID playerId);

    InstrumentDto registerInstrument(String adminToken, CreateInstrumentRequest request);

    List<PortfolioReconcileEntryDto> reconcilePortfolios(String internalToken);
}
