package com.idfinance.bff.exchange.service;

import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.exchange.dto.trade.TradeDto;

import java.util.List;

public interface TradesService {
    List<TradeDto> getTrades(AuthContext auth, String ticker, boolean mine, int page, int size);
}