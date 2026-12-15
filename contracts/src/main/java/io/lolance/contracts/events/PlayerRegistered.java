package io.lolance.contracts.events;

import java.time.Instant;
import java.util.UUID;

public record PlayerRegistered(
        UUID eventId,
        Instant occurredAt,
        int schemaVersion,
        UUID playerId,
        String displayName,
        PlayerKind kind,
        long initialBalanceMinor
) implements MemexEvent {
    public enum PlayerKind { HUMAN, BOT, MARKET_MAKER }
}