package io.lolance.notification.api.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

@Schema(description = "Запрос на создание подписки на уведомления")
public record CreateSubscriptionRequest(
        @Schema(
                description = "Тип подписки",
                allowableValues = {"PRICE_ABOVE", "PRICE_BELOW", "MARKET_PRICE_ABOVE", "MARKET_PRICE_BELOW", "MY_TRADES", "NEWS", "DAILY_DIGEST"},
                example = "MARKET_PRICE_ABOVE"
        )
        @NotBlank @Pattern(regexp = "^(PRICE_ABOVE|PRICE_BELOW|MARKET_PRICE_ABOVE|MARKET_PRICE_BELOW|MY_TRADES|NEWS|DAILY_DIGEST)$")
        String type,
        @Schema(
                description = "Тикер инструмента (обязателен для PRICE_ABOVE/PRICE_BELOW/MARKET_PRICE_ABOVE/MARKET_PRICE_BELOW, опционален для MY_TRADES/NEWS, запрещён для DAILY_DIGEST)",
                pattern = "^[A-Z0-9][A-Z0-9-]{0,14}[A-Z0-9]$",
                example = "PIN-001",
                nullable = true
        )
        @Pattern(regexp = "^[A-Z0-9][A-Z0-9-]{0,14}[A-Z0-9]$")
        String ticker,
        @Schema(
                description = "Ценовой порог в минорных единицах (> 0 для PRICE_ABOVE/PRICE_BELOW/MARKET_PRICE_ABOVE/MARKET_PRICE_BELOW; запрещён для остальных типов)",
                example = "15000",
                nullable = true
        )
        Long thresholdMinor,
        @Schema(
                description = "Одноразовая подписка: автоматически деактивируется после первого срабатывания (применимо только к PRICE_ABOVE/PRICE_BELOW/MARKET_PRICE_ABOVE/MARKET_PRICE_BELOW)",
                example = "false",
                nullable = true
        )
        Boolean oneShot
) {}
