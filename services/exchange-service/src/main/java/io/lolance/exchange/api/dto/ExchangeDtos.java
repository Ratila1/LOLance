package io.lolance.exchange.api.dto;

import io.lolance.exchange.domain.enums.OrderSide;
import io.lolance.exchange.domain.enums.OrderStatus;
import io.lolance.exchange.domain.enums.OrderType;
import io.lolance.exchange.domain.enums.TradeKind;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class ExchangeDtos {
    private ExchangeDtos() {
    }

    public record PlaceOrderRequest(
            @NotBlank
            @Pattern(regexp = "^[A-Z0-9]{2,8}$", message = "ticker must match ^[A-Z0-9]{2,8}$")
            String ticker,
            @NotNull OrderSide side,
            @NotNull OrderType type,
            @Min(value = 1, message = "quantity must be >= 1")
            @Max(value = 10_000, message = "quantity must be <= 10000")
            long quantity,
            @Max(value = 1_000_000_000_000L, message = "priceMinor must be <= 1000000000000")
            Long priceMinor
    ) {
        @AssertTrue(message = "priceMinor is required and must be >= 1 for LIMIT orders")
        public boolean isLimitPriceValid() {
            if (type != OrderType.LIMIT) {
                return true;
            }
            return priceMinor != null && priceMinor >= 1;
        }

        @AssertTrue(message = "priceMinor must be omitted for MARKET orders")
        public boolean isMarketPriceValid() {
            if (type != OrderType.MARKET) {
                return true;
            }
            return priceMinor == null;
        }
    }

    public record OrderResponse(
            UUID orderId,
            String ticker,
            OrderSide side,
            OrderType type,
            long quantity,
            Long priceMinor,
            long filledQuantity,
            Long avgFillPriceMinor,
            OrderStatus status,
            Instant createdAt,
            Instant updatedAt
    ) {
    }

    public record PortfolioResponse(
            UUID playerId,
            String displayName,
            long balanceMinor,
            long reservedMinor,
            List<PositionResponse> positions
    ) {
    }

    public record PositionResponse(
            String ticker,
            long quantity,
            long reservedQuantity,
            long avgPriceMinor
    ) {
    }

    public record OrderBookResponse(
            String ticker,
            Long lastPriceMinor,
            List<LevelResponse> bids,
            List<LevelResponse> asks,
            Instant asOf
    ) {
    }

    public record LevelResponse(
            long priceMinor,
            long quantity
    ) {
    }

    public record InstrumentResponse(
            String ticker,
            UUID memeId,
            String status,
            long lastPriceMinor,
            long totalShares,
            Instant listedAt
    ) {
    }

    public record TradeResponse(
            UUID tradeId,
            String ticker,
            long sequence,
            long priceMinor,
            long quantity,
            UUID buyerId,
            UUID sellerId,
            TradeKind kind,
            Instant executedAt
    ) {
    }

    public record QuoteResponse(
            String ticker,
            Long lastPriceMinor
    ) {
    }

    public record PortfolioReconcileEntry(
            UUID playerId,
            String displayName,
            String kind,
            long balanceMinor,
            long reservedMinor
    ) {
    }

    public record PlayerMeResponse(
            UUID playerId,
            String displayName,
            String kind,
            String email
    ) {
    }

    public record CreatePlayerRequest(
            @NotBlank @Size(min = 2, max = 64) String displayName,
            @NotBlank String kind
    ) {
    }

    public record CreatePlayerResponse(
            UUID playerId,
            String apiKey
    ) {
    }

    public record ApiKeyResponse(
            UUID playerId,
            String apiKey
    ) {
    }
}
