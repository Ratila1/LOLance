package com.idfinance.bff.meme.dto.meme;

public record MemeReactionRequest(
        Long views,
        Long likes,
        Long reposts
) {
    public MemeReactionRequest {
        views = views != null ? views : 0L;
        likes = likes != null ? likes : 0L;
        reposts = reposts != null ? reposts : 0L;
    }

    public MemeReactionRequest(long views, long likes, long reposts) {
        this(Long.valueOf(views), Long.valueOf(likes), Long.valueOf(reposts));
    }
}
