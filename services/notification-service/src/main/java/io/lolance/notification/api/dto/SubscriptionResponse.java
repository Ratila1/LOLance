package io.lolance.notification.api.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.UUID;

@Schema(description = "Подписка игрока на уведомления")
public record SubscriptionResponse(
        @Schema(description = "Уникальный идентификатор подписки", example = "57f8ae94-8dea-48fb-b7c8-63628be52979")
        UUID id,
        @Schema(description = "Тип подписки", example = "PRICE_ABOVE")
        String type,
        @Schema(description = "Тикер инструмента (если задан)", example = "PIN-001", nullable = true)
        String ticker,
        @Schema(description = "Ценовой порог в минорных единицах", example = "15000", nullable = true)
        Long thresholdMinor,
        @Schema(description = "Флаг одноразовой подписки", example = "false")
        boolean oneShot,
        @Schema(description = "Признак активности подписки", example = "true")
        boolean active
) {}