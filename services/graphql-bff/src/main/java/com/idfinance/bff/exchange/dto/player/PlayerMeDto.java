package com.idfinance.bff.exchange.dto.player;

import java.util.UUID;

public record PlayerMeDto(UUID playerId, String displayName,
                          String kind, String email) {
}