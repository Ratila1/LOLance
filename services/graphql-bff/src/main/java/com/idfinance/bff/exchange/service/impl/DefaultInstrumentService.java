package com.idfinance.bff.exchange.service.impl;

import com.idfinance.bff.core.validator.ExchangeRequestValidator;
import com.idfinance.bff.exchange.client.InstrumentClient;
import com.idfinance.bff.exchange.dto.instrument.CreateInstrumentRequest;
import com.idfinance.bff.exchange.dto.instrument.InstrumentDto;
import com.idfinance.bff.exchange.dto.instrument.InstrumentPageDto;
import com.idfinance.bff.exchange.service.InstrumentService;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
@RequiredArgsConstructor
public class DefaultInstrumentService implements InstrumentService {

    private final InstrumentClient instrumentClient;
    private final ExchangeRequestValidator validator;

    @Override
    @CircuitBreaker(name = "exchange-service")
    @Retry(name = "exchange-service")
    public List<InstrumentDto> getInstruments() {
        return instrumentClient.getInstruments();
    }

    @Override
    @CircuitBreaker(name = "exchange-service")
    @Retry(name = "exchange-service")
    public InstrumentPageDto getInstrumentsPage(int page, int size) {
        int safePage = Math.max(page, 1);
        int safeSize = Math.min(Math.max(size, 1), 100);
        InstrumentPageDto result = instrumentClient.getInstrumentsPage(safePage - 1, safeSize);
        return new InstrumentPageDto(result.items(), safePage, safeSize, result.totalElements(), result.totalPages());
    }

    @Override
    @CircuitBreaker(name = "exchange-service")
    @Retry(name = "exchange-service")
    public InstrumentDto getInstrument(String ticker) {
        validator.validateTicker(ticker);
        return instrumentClient.getInstrument(ticker);
    }

    @Override
    @CircuitBreaker(name = "exchange-service")
    @Retry(name = "exchange-service")
    public InstrumentDto registerInstrument(String adminToken, CreateInstrumentRequest request) {
        validator.validateTicker(request.ticker());
        return instrumentClient.registerInstrument(adminToken, request);
    }
}
