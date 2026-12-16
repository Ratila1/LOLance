package com.idfinance.bff.exchange.dto.instrument;

import java.util.UUID;

public record InstrumentDto(String ticker, UUID memeId, String status,
                            long lastPriceMinor, long totalShares, String listedAt) {
}