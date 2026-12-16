package com.lolance.memeservice.dto;

import com.lolance.memeservice.event.ReactionType;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

pub
lic record SpecReactionRequest(
    @NotNull ReactionType type,
    @Min(1) @Max(100_000) long count,
    String source
) {
}
