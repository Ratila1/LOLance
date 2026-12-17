package io.lolance.notification.api.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;

@Schema(description = "Код для привязки Telegram-чата")
public record TelegramLinkResponse(
        @Schema(description = "Одноразовый код привязки для команды /start <код> (null, если чат уже привязан)", example = "BW8VMP83", nullable = true)
        String code,
        @Schema(description = "Время истечения кода привязки (UTC)", nullable = true)
        Instant expiresAt,
        @Schema(description = "Username Telegram-бота", example = "lolance_notify_bot")
        String botUsername
) {}