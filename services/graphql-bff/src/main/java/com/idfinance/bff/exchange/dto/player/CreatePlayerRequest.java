package com.idfinance.bff.exchange.dto.player;

import com.idfinance.bff.core.domain.PlayerKind;

public record CreatePlayerRequest(
        String displayName,
        PlayerKind kind
) {
}
