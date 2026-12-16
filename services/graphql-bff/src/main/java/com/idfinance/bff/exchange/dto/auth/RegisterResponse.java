package com.idfinance.bff.exchange.dto.auth;

import com.idfinance.bff.exchange.dto.player.PlayerDto;

public record RegisterResponse(String message, PlayerDto player) {
}