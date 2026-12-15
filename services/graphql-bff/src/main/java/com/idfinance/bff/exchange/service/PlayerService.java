package com.idfinance.bff.exchange.service;

import com.idfinance.bff.exchange.dto.auth.ApiKeyResponse;
import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.exchange.dto.player.CreatePlayerRequest;
import com.idfinance.bff.exchange.dto.player.PlayerMeDto;

import java.util.UUID;

public interface PlayerService {
    PlayerMeDto getMe(AuthContext auth);

    ApiKeyResponse createPlayer(String adminToken, CreatePlayerRequest request);

    ApiKeyResponse rotatePlayerApiKey(String adminToken, UUID playerId);
}
