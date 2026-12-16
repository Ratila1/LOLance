package com.lolance.memeservice.security;

import java.util.UUID;

public record PlayerPrincipal(
    UUID playerId,
    String displayName,
    String kind
) {
}
