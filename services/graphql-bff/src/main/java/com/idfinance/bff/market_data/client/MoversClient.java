package com.idfinance.bff.market_data.client;

import com.idfinance.bff.market_data.dto.movers.MoversDto;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;

@HttpExchange
public interface MoversClient {

    @GetExchange("/api/analytics/top-movers")
    MoversDto getTopMovers(
            @RequestHeader(value = "Authorization", required = false) String bearerToken,
            @RequestHeader(value = "X-API-Key", required = false) String apiKey,
            @RequestParam(value = "window", defaultValue = "15m") String window,
            @RequestParam(value = "by", defaultValue = "price") String by,
            @RequestParam(value = "limit", defaultValue = "10") int limit,
            @RequestParam(value = "offset", defaultValue = "0") int offset
    );
}
