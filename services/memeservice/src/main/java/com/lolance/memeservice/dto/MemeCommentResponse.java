package com.lolance.memeservice.dto;

import java.time.Instant;

public record MemeCommentResponse(
    Long id,
    String author,
    String text,
    Instant createdAt
) {
}
