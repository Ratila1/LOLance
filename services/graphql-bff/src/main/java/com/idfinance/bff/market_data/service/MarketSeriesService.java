package com.idfinance.bff.market_data.service;

import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.market_data.dto.candle.MarketSeriesDto;

import java.util.List;

public interface MarketSeriesService {
    MarketSeriesDto getSeries(AuthContext auth, String ticker, String interval, int limit);

    List<MarketSeriesDto> getSeriesBatch(AuthContext auth, List<String> tickers, String interval, int limit);
}
