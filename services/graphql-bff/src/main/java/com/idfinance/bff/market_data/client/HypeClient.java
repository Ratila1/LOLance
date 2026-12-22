package com.idfinance.bff.market_data.client;

import com.idfinance.bff.market_data.dto.hype.HypeBatchDto;
import com.idfinance.bff.market_data.dto.hype.HypeDto;
import com.idfinance.bff.market_data.dto.hype.HypeSeriesDto;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;

@HttpExchange
public interface HypeClient {

    @GetExchange("/api/hype/{ticker}")
    HypeDto getHype(
            @RequestHeader(value = "Authorization", required = false) String bearerToken,
            @RequestHeader(value = "X-API-Key", required = false) String apiKey,
            @PathVariable("ticker") String ticker,
            @RequestParam(value = "window", defaultValue = "15m") String window
    );

    @GetExchange("/api/hype")
    HypeBatchDto getHypeBatch(
            @RequestHeader(value = "Authorization", required = false) String bearerToken,
            @RequestHeader(value = "X-API-Key", required = false) String apiKey,
            @RequestParam("tickers") String tickers,
            @RequestParam(value = "window", defaultValue = "15m") String window
    );

    @GetExchange("/api/hype/{ticker}/series")
    HypeSeriesDto getHypeSeries(
            @RequestHeader(value = "Authorization", required = false) String bearerToken,
            @RequestHeader(value = "X-API-Key", required = false) String apiKey,
            @PathVariable("ticker") String ticker,
            @RequestParam(value = "window", defaultValue = "1h") String window,
            @RequestParam(value = "step", defaultValue = "1m") String step
    );
}
