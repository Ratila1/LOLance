package io.lolance.exchange.api.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public final class AuthDtos {
    private AuthDtos() {
    }

    public record RegisterRequest(
            @Email @NotBlank String email,
            @NotBlank @Size(min = 8, max = 72) String password,
            @NotBlank @Size(min = 2, max = 64) String displayName
    ) {
    }

    public record LoginRequest(
            @Email @NotBlank String email,
            @NotBlank String password
    ) {
    }

    public record ConfirmEmailRequest(
            @NotBlank String token
    ) {
    }

    public record AuthResponse(
            String accessToken,
            String tokenType,
            long expiresInSeconds,
            PlayerResponse player
    ) {
    }

    public record RegisterResponse(
            String message,
            PlayerResponse player
    ) {
    }

    public record PlayerResponse(
            String playerId,
            String email,
            String displayName,
            boolean emailVerified
    ) {
    }
}
