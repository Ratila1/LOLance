package com.idfinance.bff.exchange.service;

import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.exchange.dto.games.MiniGameDtos;

import java.util.List;

public interface MiniGameService {
    MiniGameDtos.MiniGameStateDto getState(AuthContext auth);

    List<MiniGameDtos.MiniGameRoundDto> getHistory(AuthContext auth, String gameType, int limit);

    MiniGameDtos.MiniGameRoundDto playRoulette(AuthContext auth, MiniGameDtos.RoulettePlayRequest request);

    MiniGameDtos.MiniGameRoundDto playUpgrader(AuthContext auth, MiniGameDtos.UpgraderPlayRequest request);

    MiniGameDtos.MiniGameRoundDto playSlots(AuthContext auth, MiniGameDtos.SlotsPlayRequest request);
}
