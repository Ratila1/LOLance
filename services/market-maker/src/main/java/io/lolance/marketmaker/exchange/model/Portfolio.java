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
                        Position::quantity,
                        Long::sum));
    }

    /** Shares not locked by open SELL orders, summed per ticker. */
    public Map<String, Long> availableQuantitiesByTicker() {
        if (positions == null) {
            return Map.of();
        }
        return positions.stream()
                .filter(position -> position != null && position.ticker() != null)
                .collect(Collectors.toMap(
                        Position::ticker,
                        position -> Math.max(0L, position.quantity() - reservedOf(position)),
                        Long::sum));
    }

    /** Shares locked by open SELL orders, summed per ticker. */
    public Map<String, Long> reservedQuantitiesByTicker() {
        if (positions == null) {
            return Map.of();
        }
        return positions.stream()
                .filter(position -> position != null && position.ticker() != null)
                .collect(Collectors.toMap(
                        Position::ticker,
                        Portfolio::reservedOf,
                        Long::sum));
    }

    private static long reservedOf(Position position) {
        return position.reservedQuantity() == null ? 0L : Math.max(0L, position.reservedQuantity());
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
