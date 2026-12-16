package com.lolance.memeservice.dto;

import jakarta.validation.constraints.Min;

public record MemeReactionRequest(
    @Min(0) long views,
    @Min(0) long likes,
    @Min(0) long reposts
) {
}
