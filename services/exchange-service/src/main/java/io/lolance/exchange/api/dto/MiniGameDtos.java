package io.lolance.exchange.api.dto;

import io.lolance.exchange.domain.enums.MiniGameType;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class MiniGameDtos {
    private MiniGameDtos() {
    }

    public record RoulettePlayRequest(
            @NotNull @Min(1) Long stakeMinor,
            @NotBlank @Pattern(regexp = "^(?i)(RED|BLACK|GREEN)$", message = "color must be RED, BLACK or GREEN")
            String color
    ) {
    }

    public record UpgraderPlayRequest(
            @NotNull @Min(1) Long stakeMinor,
            @NotNull @Min(12_000) @Max(100_000) Integer targetMultiplierBps
    ) {
    }

    public record SlotsPlayRequest(
            @NotNull @Min(1) Long stakeMinor
    ) {
    }

    public record MiniGameRoundResponse(
            UUID roundId,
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
            Instant createdAt
    ) {
    }

    public record MiniGameStatsResponse(
            long totalRounds,
            long wonRounds,
            long totalWageredMinor,
            long totalPayoutMinor,
            long netProfitMinor,
            long biggestWinMinor
    ) {
    }

    public record MiniGameConfigResponse(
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

    public record MiniGameStateResponse(
            long balanceMinor,
            long reservedMinor,
            long availableMinor,
            long treasuryBalanceMinor,
            MiniGameConfigResponse config,
            MiniGameStatsResponse stats,
            List<MiniGameRoundResponse> recentRounds
    ) {
    }
}
