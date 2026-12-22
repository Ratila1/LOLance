package com.idfinance.bff.exchange.dto.player;

import java.util.UUID;

public record PlayerDto(UUID playerId, String email,
                        String displayName, boolean emailVerified) {
}