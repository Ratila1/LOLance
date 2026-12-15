package com.idfinance.bff.exchange.service.impl;

import com.idfinance.bff.core.validator.ExchangeRequestValidator;
import com.idfinance.bff.exchange.client.ExchangeClient;
import com.idfinance.bff.exchange.dto.instrument.CreateInstrumentRequest;
import com.idfinance.bff.exchange.dto.instrument.InstrumentDto;
import com.idfinance.bff.exchange.service.InstrumentService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
@RequiredArgsConstructor
public class DefaultInstrumentService implements InstrumentService {

    private final ExchangeClient exchangeClient;
    private final ExchangeRequestValidator validator;

    @Override
    public List<InstrumentDto> getInstruments() {
        return exchangeClient.getInstruments();
    }

    @Override
    public InstrumentDto getInstrument(String ticker) {
        validator.validateTicker(ticker);
        return exchangeClient.getInstrument(ticker);
    }

    @Override
    public InstrumentDto registerInstrument(String adminToken, CreateInstrumentRequest request) {
        validator.validateTicker(request.ticker());
        return exchangeClient.registerInstrument(adminToken, request);
    }
}