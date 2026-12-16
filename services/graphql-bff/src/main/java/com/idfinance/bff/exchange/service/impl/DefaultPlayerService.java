package com.idfinance.bff.exchange.service.impl;

import com.idfinance.bff.exchange.client.PlayerClient;
import com.idfinance.bff.exchange.dto.auth.ApiKeyResponse;
import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.exchange.dto.player.CreatePlayerRequest;
import com.idfinance.bff.exchange.dto.player.PlayerMeDto;
import com.idfinance.bff.exchange.service.PlayerService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.UUID;

@Service
@RequiredArgsConstructor
public class DefaultPlayerService implements PlayerService {

    private final PlayerClient playerClient;

    @Override
    public PlayerMeDto getMe(AuthContext auth) {
        return playerClient.getMe(auth.normalizedBearer(), auth.apiKey());
    }

    @Override
    public ApiKeyResponse createPlayer(String adminToken, CreatePlayerRequest request) {
        return playerClient.createPlayer(adminToken, request);
    }

    @Override
    public ApiKeyResponse rotatePlayerApiKey(String adminToken, UUID playerId) {
        return playerClient.rotatePlayerApiKey(adminToken, playerId);
    }
}
