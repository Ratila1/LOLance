package io.lolance.exchange.domain.model;

import io.lolance.exchange.domain.enums.MiniGameType;

import java.time.Instant;
import java.util.UUID;

public record MiniGameRound(
        UUID id,
        UUID playerId,
        MiniGameType gameType,
        long stakeMinor,
        long payoutMinor,
        long netMinor,
        boolean won,
        int multiplierBps,
        String selection,
        String outcomeCode,
        String outcomeDetail,
        long balanceAfterMinor,
        long treasuryBalanceAfterMinor,
        String idempotencyKey,
        Instant createdAt
) {
}
