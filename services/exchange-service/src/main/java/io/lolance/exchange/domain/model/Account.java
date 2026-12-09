package io.lolance.exchange.domain.model;

import java.util.UUID;

public record Account(
        UUID playerId,
        long balanceMinor,
        long reservedMinor
) {
    public long availableMinor() {
        return balanceMinor - reservedMinor;
    }
}
