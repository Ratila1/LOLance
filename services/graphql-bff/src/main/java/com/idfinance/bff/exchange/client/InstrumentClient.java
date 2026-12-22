package com.idfinance.bff.exchange.client;

import com.idfinance.bff.exchange.dto.instrument.CreateInstrumentRequest;
import com.idfinance.bff.exchange.dto.instrument.InstrumentDto;
import com.idfinance.bff.exchange.dto.instrument.InstrumentPageDto;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;
import org.springframework.web.service.annotation.PostExchange;

import java.util.List;

@HttpExchange
public interface InstrumentClient {

    @GetExchange("/api/instruments")
    List<InstrumentDto> getInstruments();

    @GetExchange("/api/instruments/page")
    InstrumentPageDto getInstrumentsPage(
            @RequestParam("page") int page,
            @RequestParam("size") int size
    );

    @GetExchange("/api/instruments/{ticker}")
    InstrumentDto getInstrument(@PathVariable("ticker") String ticker);

    @PostExchange("/admin/instruments")
    InstrumentDto registerInstrument(
            @RequestHeader("X-Admin-Token") String adminToken,
            @RequestBody CreateInstrumentRequest request
    );
}