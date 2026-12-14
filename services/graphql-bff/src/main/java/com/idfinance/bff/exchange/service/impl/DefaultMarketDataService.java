package com.idfinance.bff.exchange.service.impl;

import com.idfinance.bff.market_data.client.MarketDataClient;
import com.idfinance.bff.exchange.service.MarketDataService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class DefaultMarketDataService implements MarketDataService {
    private final MarketDataClient marketDataClient;
}