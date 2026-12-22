package com.idfinance.bff.exchange.dto.games;

import java.util.List;
import java.util.UUID;

public final class MiniGameDtos {
    private MiniGameDtos() {
    }

    public record RoulettePlayRequest(
            Long stakeMinor,
            String color,
            String idempotencyKey
    ) {
    }

    public record RoulettePlayBody(
            Long stakeMinor,
            String color
    ) {
    }

    public record UpgraderPlayRequest(
            Long stakeMinor,
            Integer targetMultiplierBps,
            String idempotencyKey
    ) {
    }

    public record UpgraderPlayBody(
            Long stakeMinor,
            Integer targetMultiplierBps
    ) {
    }

    public record SlotsPlayRequest(
            Long stakeMinor,
            String idempotencyKey
    ) {
    }

    public record SlotsPlayBody(
            Long stakeMinor
    ) {
    }

    public record MiniGameConfigDto(
            long minStakeMinor,
            long maxStakeMinor,
            int upgraderRtpBps,
            int upgraderMinMultiplierBps,
            int upgraderMaxMultiplierBps,
            int rouletteRedBlackMultiplierBps,
            int rouletteGreenMultiplierBps,
            int slotsMaxMultiplierBps
    ) {
    }

    public record MiniGameStatsDto(
            long totalRounds,
            long wonRounds,
            long totalWageredMinor,
            long totalPayoutMinor,
            long netProfitMinor,
            long biggestWinMinor
    ) {
    }

    public record MiniGameRoundDto(
            UUID roundId,
            String gameType,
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
            String createdAt
    ) {
    }

    public record MiniGameStateDto(
            long balanceMinor,
            long reservedMinor,
            long availableMinor,
            long treasuryBalanceMinor,
            MiniGameConfigDto config,
            MiniGameStatsDto stats,
            List<MiniGameRoundDto> recentRounds
    ) {
    }
}
