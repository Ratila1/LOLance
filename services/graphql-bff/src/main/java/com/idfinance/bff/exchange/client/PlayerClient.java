package com.idfinance.bff.exchange.client;

import com.idfinance.bff.exchange.dto.auth.ApiKeyResponse;
import com.idfinance.bff.exchange.dto.player.CreatePlayerRequest;
import com.idfinance.bff.exchange.dto.player.PlayerMeDto;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;
import org.springframework.web.service.annotation.PostExchange;

import java.util.UUID;

@HttpExchange
public interface PlayerClient {

    @GetExchange("/api/me")
    PlayerMeDto getMe(
            @RequestHeader(value = "Authorization", required = false) String bearerToken,
            @RequestHeader(value = "X-API-Key", required = false) String apiKey
    );

    @PostExchange("/admin/players")
    ApiKeyResponse createPlayer(
            @RequestHeader("X-Admin-Token") String adminToken,
            @RequestBody CreatePlayerRequest request
    );

    @PostExchange("/admin/players/{playerId}/rotate-key")
    ApiKeyResponse rotatePlayerApiKey(
            @RequestHeader("X-Admin-Token") String adminToken,
            @PathVariable("playerId") UUID playerId
    );
}
