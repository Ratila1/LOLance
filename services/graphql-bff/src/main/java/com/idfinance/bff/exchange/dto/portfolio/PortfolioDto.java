package com.idfinance.bff.exchange.dto.portfolio;

import com.idfinance.bff.exchange.dto.position.PositionDto;

import java.util.List;
import java.util.UUID;

public record PortfolioDto(UUID playerId, String displayName, long balanceMinor, long reservedMinor,
                           List<PositionDto> positions) {
}