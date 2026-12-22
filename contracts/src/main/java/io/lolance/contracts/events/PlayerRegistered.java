package io.lolance.contracts.events;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.time.Instant;
import java.util.UUID;

@JsonIgnoreProperties(ignoreUnknown = true)
public record PlayerRegistered(
        UUID eventId,
        Instant occurredAt,
        int schemaVersion,
        UUID playerId,
        String displayName,
        PlayerKind kind,
        long initialBalanceMinor
) implements MemexEvent {
    public enum PlayerKind { HUMAN, BOT, MARKET_MAKER, SYSTEM }
}
