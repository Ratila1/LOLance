package com.idfinance.bff.meme.dto.meme;

import java.util.Set;

public record CreateMemeRequest(
        String ticker,
        String title,
        String description,
        String imagePath,
        String contentType,
        Long fileSizeBytes,
        Set<String> tags
) {
}
