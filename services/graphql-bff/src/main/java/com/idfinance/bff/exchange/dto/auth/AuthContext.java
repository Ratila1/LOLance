package com.idfinance.bff.exchange.dto.auth;

public record AuthContext(String bearerToken, String apiKey) {
    public String normalizedBearer() {
        if (bearerToken == null || bearerToken.isBlank()) {
            return null;
        }
        return bearerToken.startsWith("Bearer ") ? bearerToken : "Bearer " + bearerToken;
    }
}
