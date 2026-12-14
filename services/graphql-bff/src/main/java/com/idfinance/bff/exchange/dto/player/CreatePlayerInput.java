package com.idfinance.bff.exchange.dto.player;

public record CreatePlayerInput(
        String displayName,
        PlayerKind kind
) {
    public enum PlayerKind {
        HUMAN,
        BOT,
        MARKET_MAKER,
        SYSTEM
    }
}