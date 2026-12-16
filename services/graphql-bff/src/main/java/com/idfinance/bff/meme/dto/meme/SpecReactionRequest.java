package com.idfinance.bff.meme.dto.meme;

import com.idfinance.bff.core.domain.ReactionType;

public record SpecReactionRequest(
        ReactionType type,
        long count,
        String source
) {
}
