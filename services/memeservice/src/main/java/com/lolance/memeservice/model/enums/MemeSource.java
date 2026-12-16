package com.lolance.memeservice.model.enums;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum MemeSource {
    TELEGRAM_MEMACHH("memachh", "life"),
    TELEGRAM_ITHUMOR("ithumor", "it"),
    TELEGRAM_TWITT_OTA("twitt_ota", "twitter"),
    TELEGRAM_RETRA("retra", "reddit"),
    PINTEREST(null, "classic"),
    STARTER(null, "classic"),
    MANUAL(null, "general");

    private final String channelUsername;
    private final String defaultTag;

    public boolean isTelegram() {
        return channelUsername != null;
    }
}
