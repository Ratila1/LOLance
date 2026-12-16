package com.idfinance.bff.exchange.dto.instrument;

import java.util.UUID;

public record CreateInstrumentRequest(
        String ticker,
        UUID memeId,
        long initialPriceMinor,
        long totalShares,
        UUID marketMakerPlayerId
) {
}