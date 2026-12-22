package com.idfinance.bff.exchange.controller;

import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.exchange.dto.games.MiniGameDtos;
import com.idfinance.bff.exchange.service.MiniGameService;
import lombok.RequiredArgsConstructor;
import org.springframework.graphql.data.method.annotation.Argument;
import org.springframework.graphql.data.method.annotation.ContextValue;
import org.springframework.graphql.data.method.annotation.MutationMapping;
import org.springframework.graphql.data.method.annotation.QueryMapping;
import org.springframework.stereotype.Controller;

import java.util.List;

import static com.idfinance.bff.core.util.AuthUtil.safeAuth;

@Controller
@RequiredArgsConstructor
public class MiniGameController {

    private final MiniGameService miniGameService;

    @QueryMapping
    public MiniGameDtos.MiniGameStateDto miniGameState(
            @ContextValue(name = "authContext", required = false) AuthContext auth
    ) {
        return miniGameService.getState(safeAuth(auth));
    }

    @QueryMapping
    public List<MiniGameDtos.MiniGameRoundDto> miniGameHistory(
            @ContextValue(name = "authContext", required = false) AuthContext auth,
            @Argument String gameType,
            @Argument int limit
    ) {
        return miniGameService.getHistory(safeAuth(auth), gameType, limit);
    }

    @MutationMapping
    public MiniGameDtos.MiniGameRoundDto playRoulette(
            @ContextValue(name = "authContext", required = false) AuthContext auth,
            @Argument MiniGameDtos.RoulettePlayRequest input
    ) {
        return miniGameService.playRoulette(safeAuth(auth), input);
    }

    @MutationMapping
    public MiniGameDtos.MiniGameRoundDto playUpgrader(
            @ContextValue(name = "authContext", required = false) AuthContext auth,
            @Argument MiniGameDtos.UpgraderPlayRequest input
    ) {
        return miniGameService.playUpgrader(safeAuth(auth), input);
    }

    @MutationMapping
    public MiniGameDtos.MiniGameRoundDto playSlots(
            @ContextValue(name = "authContext", required = false) AuthContext auth,
            @Argument MiniGameDtos.SlotsPlayRequest input
    ) {
        return miniGameService.playSlots(safeAuth(auth), input);
    }
}
