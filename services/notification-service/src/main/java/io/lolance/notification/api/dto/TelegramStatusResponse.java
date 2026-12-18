package io.lolance.notification.api.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Текущий статус привязки Telegram-чата")
public record TelegramStatusResponse(
        @Schema(description = "Привязан ли Telegram-чат к аккаунту игрока", example = "true")
        boolean linked,
        @Schema(description = "Маскированный идентификатор Telegram-чата", example = "12***89", nullable = true)
        String chatIdMasked,
        @Schema(description = "Username Telegram-бота без @", example = "lolance_notify_bot", nullable = true)
        String botUsername
) {
    public TelegramStatusResponse(boolean linked, String chatIdMasked) {
        this(linked, chatIdMasked, null);
    }
}
