package io.lolance.exchange.infrastructure.security;

import java.util.UUID;

public record PlayerPrincipal(
        UUID playerId,
        String email,
        String kind,
        String displayName
) {
}
