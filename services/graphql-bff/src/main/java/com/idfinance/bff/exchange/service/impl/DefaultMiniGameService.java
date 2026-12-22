package com.idfinance.bff.exchange.service.impl;

import com.idfinance.bff.exchange.client.MiniGameClient;
import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.exchange.dto.games.MiniGameDtos;
import com.idfinance.bff.exchange.service.MiniGameService;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
@RequiredArgsConstructor
public class DefaultMiniGameService implements MiniGameService {

    private final MiniGameClient miniGameClient;

    @Override
    @CircuitBreaker(name = "exchange-service")
    @Retry(name = "exchange-service")
    public MiniGameDtos.MiniGameStateDto getState(AuthContext auth) {
        return miniGameClient.getState(auth.normalizedBearer(), auth.apiKey());
    }

    @Override
    @CircuitBreaker(name = "exchange-service")
    @Retry(name = "exchange-service")
    public List<MiniGameDtos.MiniGameRoundDto> getHistory(AuthContext auth, String gameType, int limit) {
        int bounded = Math.max(1, Math.min(100, limit <= 0 ? 30 : limit));
        return miniGameClient.getHistory(auth.normalizedBearer(), auth.apiKey(), gameType, bounded);
    }

    @Override
    @CircuitBreaker(name = "exchange-service")
    public MiniGameDtos.MiniGameRoundDto playRoulette(AuthContext auth, MiniGameDtos.RoulettePlayRequest request) {
        return miniGameClient.playRoulette(
                auth.normalizedBearer(),
                auth.apiKey(),
                request.idempotencyKey(),
                new MiniGameDtos.RoulettePlayBody(request.stakeMinor(), request.color())
        );
    }

    @Override
    @CircuitBreaker(name = "exchange-service")
    public MiniGameDtos.MiniGameRoundDto playUpgrader(AuthContext auth, MiniGameDtos.UpgraderPlayRequest request) {
        return miniGameClient.playUpgrader(
                auth.normalizedBearer(),
                auth.apiKey(),
                request.idempotencyKey(),
                new MiniGameDtos.UpgraderPlayBody(request.stakeMinor(), request.targetMultiplierBps())
        );
    }

    @Override
    @CircuitBreaker(name = "exchange-service")
    public MiniGameDtos.MiniGameRoundDto playSlots(AuthContext auth, MiniGameDtos.SlotsPlayRequest request) {
        return miniGameClient.playSlots(
                auth.normalizedBearer(),
                auth.apiKey(),
                request.idempotencyKey(),
                new MiniGameDtos.SlotsPlayBody(request.stakeMinor())
        );
    }
}
