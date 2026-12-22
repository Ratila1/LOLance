package com.idfinance.bff.exchange.dto.auth;

public record AuthContext(String bearerToken, String apiKey) {
    public String normalizedBearer() {
        if (bearerToken == null || bearerToken.isBlank()) {
            return null;
        }
        // Forward the client's Authorization header as-is; downstream services validate it.
        return bearerToken;
    }
}
