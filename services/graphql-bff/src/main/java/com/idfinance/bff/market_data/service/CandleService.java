package com.idfinance.bff.market_data.service;

import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.market_data.dto.candle.CandleDto;

import java.util.List;

public interface CandleService {
    List<CandleDto> getCandles(AuthContext auth, String ticker, String interval, String from, String to, int limit);
}
