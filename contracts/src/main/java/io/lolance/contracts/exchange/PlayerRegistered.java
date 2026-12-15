package io.lolance.contracts.exchange;

public record PlayerRegistered(
        String eventId,
        String eventType,
        int schemaVersion,
        String occurredAt,
        String playerId,
        String displayName,
        PlayerKind kind,
        long initialBalanceMinor
) {}
