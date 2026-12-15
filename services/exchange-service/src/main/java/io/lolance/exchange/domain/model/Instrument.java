package io.lolance.exchange.domain.model;

import io.lolance.exchange.domain.enums.InstrumentStatus;

import java.time.Instant;
import java.util.UUID;

public record Instrument(
        String ticker,
        UUID memeId,
        InstrumentStatus status,
        long lastPriceMinor,
        long totalShares,
        Instant listedAt
) {
}
