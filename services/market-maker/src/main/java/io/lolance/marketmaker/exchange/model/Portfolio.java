package io.lolance.marketmaker.exchange.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@JsonIgnoreProperties(ignoreUnknown = true)
public record Portfolio(
        String playerId,
        String displayName,
        Long balanceMinor,
        Long reservedMinor,
        List<Position> positions
) {
    public Map<String, Long> quantitiesByTicker() {
        if (positions == null) {
            return Map.of();
        }
        return positions.stream()
                .filter(position -> position != null && position.ticker() != null)
                .collect(Collectors.toMap(
                        Position::ticker,
                        position -> position.quantity(),
                        Long::sum));
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Position(
            String ticker,
            long quantity,
            Long reservedQuantity,
            Long avgPriceMinor
    ) {
    }
}
