package com.idfinance.bff.exchange.service;

import com.idfinance.bff.exchange.dto.instrument.CreateInstrumentRequest;
import com.idfinance.bff.exchange.dto.instrument.InstrumentDto;
import com.idfinance.bff.exchange.dto.instrument.InstrumentPageDto;

import java.util.List;

public interface InstrumentService {
    List<InstrumentDto> getInstruments();

    InstrumentPageDto getInstrumentsPage(int page, int size);

    InstrumentDto getInstrument(String ticker);

    InstrumentDto registerInstrument(String adminToken, CreateInstrumentRequest request);
}