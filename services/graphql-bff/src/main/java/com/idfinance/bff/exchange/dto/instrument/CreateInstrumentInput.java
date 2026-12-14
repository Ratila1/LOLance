package com.idfinance.bff.exchange.dto.instrument;

import java.util.UUID;

public record CreateInstrumentInput(
        String ticker,
        UUID memeId,
        long initialPriceMinor,
        long totalShares,
        UUID marketMakerPlayerId
) {
}