package com.idfinance.bff.exchange.service;

import com.idfinance.bff.exchange.dto.instrument.InstrumentDto;

import java.util.List;

public interface InstrumentService {
    List<InstrumentDto> getInstruments();

    InstrumentDto getInstrument(String ticker);
}
