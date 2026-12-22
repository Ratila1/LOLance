package io.lolance.exchange.api.controller;

import io.lolance.exchange.api.dto.MiniGameDtos;
import io.lolance.exchange.api.error.ApiException;
import io.lolance.exchange.application.games.MiniGameService;
import io.lolance.exchange.infrastructure.security.PlayerPrincipal;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/games")
public class MiniGameController {
    private final MiniGameService miniGameService;

    public MiniGameController(MiniGameService miniGameService) {
        this.miniGameService = miniGameService;
    }

    @GetMapping("/state")
    public MiniGameDtos.MiniGameStateResponse state(@AuthenticationPrincipal PlayerPrincipal principal) {
        return miniGameService.getState(requirePlayerId(principal));
    }

    @GetMapping("/history")
    public List<MiniGameDtos.MiniGameRoundResponse> history(
            @AuthenticationPrincipal PlayerPrincipal principal,
            @Parameter(schema = @Schema(allowableValues = {"ROULETTE", "UPGRADER", "SLOTS", "ALL"}))
            @RequestParam(required = false) String gameType,
            @Parameter(schema = @Schema(type = "integer", format = "int32", minimum = "1", maximum = "100", defaultValue = "30"))
            @RequestParam(defaultValue = "30") int limit
    ) {
        return miniGameService.getHistory(requirePlayerId(principal), gameType, limit);
    }

    @PostMapping("/roulette/play")
    public MiniGameDtos.MiniGameRoundResponse playRoulette(
            @AuthenticationPrincipal PlayerPrincipal principal,
            @Parameter(schema = @Schema(maxLength = 64))
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody MiniGameDtos.RoulettePlayRequest request
    ) {
        return miniGameService.playRoulette(requirePlayerId(principal), idempotencyKey, request);
    }

    @PostMapping("/upgrader/play")
    public MiniGameDtos.MiniGameRoundResponse playUpgrader(
            @AuthenticationPrincipal PlayerPrincipal principal,
            @Parameter(schema = @Schema(maxLength = 64))
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody MiniGameDtos.UpgraderPlayRequest request
    ) {
        return miniGameService.playUpgrader(requirePlayerId(principal), idempotencyKey, request);
    }

    @PostMapping("/slots/play")
    public MiniGameDtos.MiniGameRoundResponse playSlots(
            @AuthenticationPrincipal PlayerPrincipal principal,
            @Parameter(schema = @Schema(maxLength = 64))
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody MiniGameDtos.SlotsPlayRequest request
    ) {
        return miniGameService.playSlots(requirePlayerId(principal), idempotencyKey, request);
    }

    private static UUID requirePlayerId(PlayerPrincipal principal) {
        if (principal == null) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "Authentication required");
        }
        return principal.playerId();
    }
}
