package io.lolance.notification.api.dto;

import java.time.Instant;

public record TelegramLinkResponse(
        String code,
        Instant expiresAt,
        String botUsername
) {}