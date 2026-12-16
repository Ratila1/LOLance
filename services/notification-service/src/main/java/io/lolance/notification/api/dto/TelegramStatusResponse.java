package io.lolance.notification.api.dto;

public record TelegramStatusResponse(
        boolean linked,
        String chatIdMasked
) {}
