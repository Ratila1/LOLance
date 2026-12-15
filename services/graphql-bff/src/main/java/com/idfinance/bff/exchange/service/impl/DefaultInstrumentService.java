package com.idfinance.bff.exchange.service.impl;

import com.idfinance.bff.core.validator.ExchangeRequestValidator;
import com.idfinance.bff.exchange.client.InstrumentClient;
import com.idfinance.bff.exchange.dto.instrument.CreateInstrumentRequest;
import com.idfinance.bff.exchange.dto.instrument.InstrumentDto;
import com.idfinance.bff.exchange.service.InstrumentService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
@RequiredArgsConstructor
public class DefaultInstrumentService implements InstrumentService {

    private final InstrumentClient instrumentClient;
    private final ExchangeRequestValidator validator;

    @Override
    public List<InstrumentDto> getInstruments() {
        return instrumentClient.getInstruments();
    }

    @Override
    public InstrumentDto getInstrument(String ticker) {
        validator.validateTicker(ticker);
        return instrumentClient.getInstrument(ticker);
    }

    @Override
    public InstrumentDto registerInstrument(String adminToken, CreateInstrumentRequest request) {
        validator.validateTicker(request.ticker());
        return instrumentClient.registerInstrument(adminToken, request);
    }
}
