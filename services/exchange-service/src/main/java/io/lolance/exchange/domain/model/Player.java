package io.lolance.exchange.domain.model;

import io.lolance.exchange.domain.enums.PlayerKind;
import io.lolance.exchange.domain.enums.PlayerStatus;

import java.time.Instant;
import java.util.UUID;

public record Player(
        UUID id,
        String displayName,
        PlayerKind kind,
        PlayerStatus status,
        String avatarUrl,
        String bio,
        Instant createdAt,
        Instant updatedAt
) {
}