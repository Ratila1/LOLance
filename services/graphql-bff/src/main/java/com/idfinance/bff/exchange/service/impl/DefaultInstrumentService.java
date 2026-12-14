package com.idfinance.bff.exchange.service.impl;

import com.idfinance.bff.exchange.client.ExchangeClient;
import com.idfinance.bff.exchange.dto.instrument.InstrumentDto;
import com.idfinance.bff.exchange.service.InstrumentService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
@RequiredArgsConstructor
public class DefaultInstrumentService implements InstrumentService {

    private final ExchangeClient exchangeClient;

    @Override
    public List<InstrumentDto> getInstruments() {
        return exchangeClient.getInstruments();
    }

    @Override
    public InstrumentDto getInstrument(String ticker) {
        return exchangeClient.getInstrument(ticker);
    }
}