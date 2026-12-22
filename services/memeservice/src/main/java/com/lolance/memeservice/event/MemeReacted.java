package com.lolance.memeservice.event;

import java.util.UUID;

public record MemeReacted(
    UUID memeId,
    String ticker,
    long views,
    long likes,
    long reposts,
    String source
) {
}