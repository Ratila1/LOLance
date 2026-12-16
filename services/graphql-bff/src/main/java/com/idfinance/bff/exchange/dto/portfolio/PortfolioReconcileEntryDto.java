package com.idfinance.bff.exchange.dto.portfolio;

import java.util.UUID;

public record PortfolioReconcileEntryDto(
        UUID playerId,
        String displayName,
        String kind,
        long balanceMinor,
        long reservedMinor
) {
}