package com.idfinance.bff.exchange.client;

import com.idfinance.bff.exchange.dto.games.MiniGameDtos;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;
import org.springframework.web.service.annotation.PostExchange;

import java.util.List;

@HttpExchange
public interface MiniGameClient {

    @GetExchange("/api/games/state")
    MiniGameDtos.MiniGameStateDto getState(
            @RequestHeader(value = "Authorization", required = false) String bearerToken,
            @RequestHeader(value = "X-API-Key", required = false) String apiKey
    );

    @GetExchange("/api/games/history")
    List<MiniGameDtos.MiniGameRoundDto> getHistory(
            @RequestHeader(value = "Authorization", required = false) String bearerToken,
            @RequestHeader(value = "X-API-Key", required = false) String apiKey,
            @RequestParam(value = "gameType", required = false) String gameType,
            @RequestParam(value = "limit", defaultValue = "30") int limit
    );

    @PostExchange("/api/games/roulette/play")
    MiniGameDtos.MiniGameRoundDto playRoulette(
            @RequestHeader(value = "Authorization", required = false) String bearerToken,
            @RequestHeader(value = "X-API-Key", required = false) String apiKey,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody MiniGameDtos.RoulettePlayBody body
    );

    @PostExchange("/api/games/upgrader/play")
    MiniGameDtos.MiniGameRoundDto playUpgrader(
            @RequestHeader(value = "Authorization", required = false) String bearerToken,
            @RequestHeader(value = "X-API-Key", required = false) String apiKey,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody MiniGameDtos.UpgraderPlayBody body
    );

    @PostExchange("/api/games/slots/play")
    MiniGameDtos.MiniGameRoundDto playSlots(
            @RequestHeader(value = "Authorization", required = false) String bearerToken,
            @RequestHeader(value = "X-API-Key", required = false) String apiKey,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody MiniGameDtos.SlotsPlayBody body
    );
}
