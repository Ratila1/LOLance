package com.idfinance.bff.exchange.service.impl;

import com.idfinance.bff.exchange.client.PlayerClient;
import com.idfinance.bff.exchange.dto.auth.ApiKeyResponse;
import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.exchange.dto.player.CreatePlayerRequest;
import com.idfinance.bff.exchange.dto.player.PlayerMeDto;
import com.idfinance.bff.exchange.service.PlayerService;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.UUID;

@Service
@RequiredArgsConstructor
public class DefaultPlayerService implements PlayerService {

    private final PlayerClient playerClient;

    @Override
    @CircuitBreaker(name = "exchange-service")
    @Retry(name = "exchange-service")
    public PlayerMeDto getMe(AuthContext auth) {
        return playerClient.getMe(auth.normalizedBearer(), auth.apiKey());
    }

    @Override
    @CircuitBreaker(name = "exchange-service")
    @Retry(name = "exchange-service")
    public ApiKeyResponse createPlayer(String adminToken, CreatePlayerRequest request) {
        return playerClient.createPlayer(adminToken, request);
    }

    @Override
    @CircuitBreaker(name = "exchange-service")
    @Retry(name = "exchange-service")
    public ApiKeyResponse rotatePlayerApiKey(String adminToken, UUID playerId) {
        return playerClient.rotatePlayerApiKey(adminToken, playerId);
    }
}
