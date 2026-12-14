package com.idfinance.bff.exchange.dto.player;

public record CreatePlayerRequest(
        String displayName,
        String kind
) {
}
