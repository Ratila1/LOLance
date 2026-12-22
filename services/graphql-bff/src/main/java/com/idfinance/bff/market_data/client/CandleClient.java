package com.idfinance.bff.market_data.client;

import com.idfinance.bff.market_data.dto.candle.CandleDto;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;

import java.util.List;

@HttpExchange
public interface CandleClient {

    @GetExchange("/api/candles/{ticker}")
    List<CandleDto> getCandles(
            @RequestHeader(value = "Authorization", required = false) String bearerToken,
            @RequestHeader(value = "X-API-Key", required = false) String apiKey,
            @PathVariable("ticker") String ticker,
            @RequestParam(value = "interval", defaultValue = "1m") String interval,
            @RequestParam(value = "from", required = false) String from,
            @RequestParam(value = "to", required = false) String to,
            @RequestParam(value = "limit", defaultValue = "100") int limit
    );
}
