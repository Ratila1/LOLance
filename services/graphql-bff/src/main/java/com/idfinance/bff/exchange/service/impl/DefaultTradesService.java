package com.idfinance.bff.exchange.service.impl;

import com.idfinance.bff.core.validator.ExchangeRequestValidator;
import com.idfinance.bff.exchange.client.ExchangeClient;
import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.exchange.dto.trade.TradeDto;
import com.idfinance.bff.exchange.service.TradesService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
@RequiredArgsConstructor
public class DefaultTradesService implements TradesService {

    private final ExchangeClient exchangeClient;
    private final ExchangeRequestValidator validator;

    @Override
    public List<TradeDto> getTrades(AuthContext auth, String ticker, boolean mine, int page, int size) {
        if (ticker != null && !ticker.isBlank()) {
            validator.validateTicker(ticker);
        }
        return exchangeClient.getTrades(auth.normalizedBearer(), auth.apiKey(), ticker, mine, page, size);
    }
}