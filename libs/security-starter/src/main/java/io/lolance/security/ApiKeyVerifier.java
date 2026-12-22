package io.lolance.security;

import java.util.Optional;

public interface ApiKeyVerifier {
    Optional<PlayerPrincipal> verify(String apiKey);

    default Optional<PlayerPrincipal> verifyBearerToken(String bearerToken) {
        return Optional.empty();
    }
}