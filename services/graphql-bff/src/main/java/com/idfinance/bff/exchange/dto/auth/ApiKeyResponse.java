package com.idfinance.bff.exchange.dto.auth;

import java.util.UUID;

public record ApiKeyResponse(
        UUID playerId,
        String apiKey
) {
}