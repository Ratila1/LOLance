package com.idfinance.bff.exchange.client;

import com.idfinance.bff.exchange.dto.trade.TradeDto;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;

import java.util.List;

@HttpExchange
public interface TradesClient {

    @GetExchange("/api/trades")
    List<TradeDto> getTrades(
            @RequestHeader(value = "Authorization", required = false) String bearerToken,
            @RequestHeader(value = "X-API-Key", required = false) String apiKey,
            @RequestParam(value = "ticker", required = false) String ticker,
            @RequestParam(value = "mine", defaultValue = "false") boolean mine,
            @RequestParam(value = "page", defaultValue = "0") int page,
            @RequestParam(value = "size", defaultValue = "20") int size
    );
}