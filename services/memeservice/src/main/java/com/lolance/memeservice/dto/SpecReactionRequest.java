package com.lolance.memeservice.dto;

import io.lolance.contracts.events.HypeEvent.ReactionType;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

public record SpecReactionRequest(
    @NotNull ReactionType type,
    @Min(1) @Max(100_000) long count,
    String source
) {
}
