package com.idfinance.bff.market_data.service;

import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.market_data.dto.hype.HypeBatchDto;
import com.idfinance.bff.market_data.dto.hype.HypeDto;
import com.idfinance.bff.market_data.dto.hype.HypeSeriesDto;

import java.util.List;

public interface HypeService {
    HypeDto getHype(AuthContext auth, String ticker, String window);

    HypeBatchDto getHypeBatch(AuthContext auth, List<String> tickers, String window);

    HypeSeriesDto getHypeSeries(AuthContext auth, String ticker, String window, String step);
}
