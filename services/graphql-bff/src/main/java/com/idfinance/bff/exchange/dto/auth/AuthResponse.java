package com.idfinance.bff.exchange.dto.auth;

import com.idfinance.bff.exchange.dto.player.PlayerDto;

public record AuthResponse(String accessToken, String tokenType,
                           long expiresInSeconds, PlayerDto player) {
}