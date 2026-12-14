package com.idfinance.bff.exchange.controller;

import com.idfinance.bff.exchange.dto.instrument.InstrumentDto;
import com.idfinance.bff.exchange.service.InstrumentService;
import lombok.RequiredArgsConstructor;
import org.springframework.graphql.data.method.annotation.Argument;
import org.springframework.graphql.data.method.annotation.QueryMapping;
import org.springframework.stereotype.Controller;

import java.util.List;

@Controller
@RequiredArgsConstructor
public class InstrumentController {

    private final InstrumentService instrumentService;

    @QueryMapping
    public List<InstrumentDto> instruments() {
        return instrumentService.getInstruments();
    }

    @QueryMapping
    public InstrumentDto instrument(@Argument String ticker) {
        return instrumentService.getInstrument(ticker);
    }
}