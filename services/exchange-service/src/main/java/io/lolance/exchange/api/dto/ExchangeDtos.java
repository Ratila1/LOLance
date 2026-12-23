package io.lolance.exchange.api.dto;

import io.lolance.exchange.domain.enums.OrderSide;
import io.lolance.exchange.domain.enums.OrderStatus;
import io.lolance.exchange.domain.enums.OrderType;
import io.lolance.exchange.domain.enums.TradeKind;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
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

    @Schema(name = "PlaceOrderRequest")
    public record PlaceOrderRequest(
            @NotBlank
            @Pattern(regexp = "^[A-Z0-9][A-Z0-9-]{1,15}$", message = "ticker must match ^[A-Z0-9][A-Z0-9-]{1,15}$")
            String ticker,
            @NotNull OrderSide side,
            @NotNull OrderType type,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            @Min(value = 1, message = "quantity must be >= 1")
            @Max(value = 10_000, message = "quantity must be <= 10000")
            long quantity,
            @Schema(nullable = true, minimum = "1",
                    description = "Required for LIMIT, must be omitted for MARKET.")
            @Max(value = 1_000_000_000_000L, message = "priceMinor must be <= 1000000000000")
            Long priceMinor
    ) {
        @Schema(hidden = true)
        @AssertTrue(message = "priceMinor is required and must be >= 1 for LIMIT orders")
        public boolean isLimitPriceValid() {
            if (type != OrderType.LIMIT) {
                return true;
            }
            return priceMinor != null && priceMinor >= 1;
        }

        @Schema(hidden = true)
        @AssertTrue(message = "priceMinor must be omitted for MARKET orders")
        public boolean isMarketPriceValid() {
            if (type != OrderType.MARKET) {
                return true;
            }
            return priceMinor == null;
        }
    }

    @Schema(name = "Order")
    public record OrderResponse(
            UUID orderId,
            String ticker,
            OrderSide side,
            OrderType type,
            long quantity,
            @Schema(nullable = true) Long priceMinor,
            long filledQuantity,
            @Schema(nullable = true) Long avgFillPriceMinor,
            OrderStatus status,
            @Schema(nullable = true) String statusReason,
            Instant createdAt,
            Instant updatedAt
    ) {
    }

    @Schema(name = "Portfolio")
    public record PortfolioResponse(
            UUID playerId,
            String displayName,
            long balanceMinor,
            long reservedMinor,
            List<PositionResponse> positions
    ) {
    }

    @Schema(name = "Position")
    public record PositionResponse(
            String ticker,
            long quantity,
            long reservedQuantity,
            long avgPriceMinor
    ) {
    }

    @Schema(name = "OrderBook")
    public record OrderBookResponse(
            String ticker,
            @Schema(nullable = true) Long lastPriceMinor,
            List<LevelResponse> bids,
            List<LevelResponse> asks,
            Instant asOf
    ) {
    }

    @Schema(name = "Level")
    public record LevelResponse(
            long priceMinor,
            long quantity
    ) {
    }

    @Schema(name = "Instrument")
    public record InstrumentResponse(
            String ticker,
            UUID memeId,
            @Schema(allowableValues = {"TRADING", "DELISTED"})
            String status,
            long lastPriceMinor,
            long totalShares,
            Instant listedAt,
            long initialPriceMinor
    ) {
    }

    @Schema(name = "InstrumentPage")
    public record InstrumentPageResponse(
            List<InstrumentResponse> items,
            int page,
            int size,
            long totalElements,
            int totalPages
    ) {
    }

    @Schema(name = "Trade")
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

    @Schema(name = "Quote")
    public record QuoteResponse(
            String ticker,
            @Schema(nullable = true) Long lastPriceMinor
    ) {
    }

    public record PortfolioReconcileEntry(
            UUID playerId,
            String displayName,
            String kind,
            long balanceMinor,
            long reservedMinor,
            List<PositionResponse> positions
    ) {
        public PortfolioReconcileEntry(
                UUID playerId,
                String displayName,
                String kind,
                long balanceMinor,
                long reservedMinor
        ) {
            this(playerId, displayName, kind, balanceMinor, reservedMinor, List.of());
        }
    }

    @Schema(name = "BatchOrderItem")
    public record BatchPlaceOrderItem(
            @NotBlank @Size(max = 64) String idempotencyKey,
            @NotNull @Valid PlaceOrderRequest order
    ) {
    }

    @Schema(name = "BatchPlaceOrdersRequest")
    public record BatchPlaceOrdersRequest(
            @NotNull @Size(min = 1, max = 100)
            List<@NotNull @Valid BatchPlaceOrderItem> items
    ) {
    }

    @Schema(name = "BatchPlaceItemResult")
    public record BatchPlaceItemResult(
            int index,
            boolean success,
            @Schema(nullable = true) OrderResponse order,
            @Schema(nullable = true) String errorCode,
            @Schema(nullable = true) String errorMessage
    ) {
    }

    @Schema(name = "BatchCancelOrdersRequest")
    public record BatchCancelOrdersRequest(
            @NotNull @Size(min = 1, max = 100)
            List<@NotNull UUID> orderIds
    ) {
    }

    @Schema(name = "BatchCancelItemResult")
    public record BatchCancelItemResult(
            UUID orderId,
            boolean success,
            @Schema(nullable = true) OrderResponse order,
            @Schema(nullable = true) String errorCode,
            @Schema(nullable = true) String errorMessage
    ) {
    }

    @Schema(name = "PlayerMe")
    public record PlayerMeResponse(
            UUID playerId,
            String displayName,
            @Schema(allowableValues = {"HUMAN", "BOT", "MARKET_MAKER", "SYSTEM"})
            String kind,
            @Schema(nullable = true, format = "email") String email,
            @Schema(nullable = true) String avatarUrl
    ) {
        public PlayerMeResponse(UUID playerId, String displayName, String kind, String email) {
            this(playerId, displayName, kind, email, null);
        }
    }

    @Schema(name = "UpdateAvatarRequest")
    public record UpdateAvatarRequest(
            @Schema(nullable = true) String avatarUrl
    ) {
    }

    public record CreatePlayerRequest(
            @NotBlank @Size(min = 2, max = 64) String displayName,
            @Schema(allowableValues = {"HUMAN", "BOT", "MARKET_MAKER", "SYSTEM"})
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
