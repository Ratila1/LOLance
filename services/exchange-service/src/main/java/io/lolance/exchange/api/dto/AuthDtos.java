package io.lolance.exchange.api.dto;

import io.swagger.v3.oas.annotations.media.Schema;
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
            @NotBlank @Email String email,
            @NotBlank String code
    ) {
    }

    public record RefreshTokenRequest(
            @NotBlank String refreshToken
    ) {
    }

    public record AuthResponse(
            String accessToken,
            @Schema(example = "Bearer") String tokenType,
            long expiresInSeconds,
            String refreshToken,
            long refreshExpiresInSeconds,
            PlayerResponse player
    ) {
    }

    public record RegisterResponse(
            String message,
            PlayerResponse player
    ) {
    }

    public record PlayerResponse(
            @Schema(format = "uuid") String playerId,
            @Schema(nullable = true, format = "email") String email,
            String displayName,
            boolean emailVerified
    ) {
    }
}
